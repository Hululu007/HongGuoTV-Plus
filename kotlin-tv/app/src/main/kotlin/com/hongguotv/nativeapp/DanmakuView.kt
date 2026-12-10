// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import com.hongguotv.core.Danmaku
import com.hongguotv.core.DanmakuEmoji
import com.hongguotv.core.DanmakuLoader
import com.hongguotv.core.DanmakuPrefs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 滚动弹幕覆盖层：普通 View + onDraw，与视频同一个容器、不参与画面旋转。
 * Handler 定时续帧，onDraw 每帧读播放器实时进度并自持续刷新；不缓存快照、不依赖状态机，
 * 旋转/切集/暂停的时序错位在下一帧自动纠正。文字预烤成 Bitmap，每帧只做 1:1 blit。
 */
class DanmakuView(
    context: Context,
    textSizeSp: Float = 20f,
    crossMs: Long = 9_000L,
) : View(context), DanmakuRenderer {

    private data class Scheduled(
        val text: String,          // 纯正文，不含 ×N；位图 key 也用正文，跨重排复用率更高
        val color: Int,
        val startMs: Long,
        val endMs: Long,
        val lane: Int,
        val widthPx: Float,        // 正文 + 数字后缀的最大宽度，用于轨道间距与入场位置
        val bodyWidthPx: Float,    // 正文宽度，数字后缀贴在其右侧
        val repeat: Int,           // 合并条数 N；<=1 表示无后缀
        // 每帧查缓存用的 key 在排程时算一次，避免 onDraw 逐条 new TextKey 制造 GC 抖动。
        val cacheKey: TextKey,
    ) {
        /** 从左边缘进入、完全出屏的线性位置；分母恒为 travelMs。 */
        fun xAt(timeMs: Long, viewportWidth: Int): Float =
            viewportWidth - (viewportWidth + widthPx) * (timeMs - startMs).toFloat() / (endMs - startMs).toFloat()

        /**
         * ×N 递增动效，按弹幕行程进度驱动（与速度自适应）：
         * 入场后先保持 ×1 不动，等滚到行程 REPEAT_START_PCT%（快到屏幕中间、进入中央凹视觉区）
         * 才开始递增，每个数字停留 REPEAT_STEP_MS；最晚 REPEAT_END_PCT% 处跳到 ×N，
         * 留一段行程稳定展示最终值。纯整数运算。
         */
        fun repeatAt(timeMs: Long): Int {
            if (repeat <= 1) return repeat
            val steps = repeat - 1
            val travel = endMs - startMs
            if (travel <= 0L) return repeat
            // 起点/终点都按行程百分比，倍速越快绝对时间越短，动效自然跟上。
            val delay = travel * REPEAT_START_PCT / 100
            // 动效窗口 = 起点到终点的行程时间；N 太大时压缩步长以在终点前跳完。
            val window = travel * (REPEAT_END_PCT - REPEAT_START_PCT) / 100
            val growMs = (steps * REPEAT_STEP_MS).coerceAtMost(window)
            val elapsed = timeMs - startMs - delay
            if (elapsed <= 0L) return 1
            if (elapsed >= growMs) return repeat
            // 按步递增：每步至少停留 growMs/steps，不会一帧跳过多个。
            return 1 + (elapsed * steps / growMs).toInt().coerceIn(0, steps)
        }
    }

    /** 排程中间数据：正文 + 合并条数。repeat=1 表示未合并。 */
    private data class Prepared(val text: String, val color: Int, val at: Long, val repeat: Int)

    // 描边衬底 + 纯色填充，只在烤位图时用；每帧绘制走 bitmapPaint。
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        color = Color.WHITE
    }
    private val outline = Paint(fill).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = Color.BLACK
    }

    private var scheduled: List<Scheduled> = emptyList()
    private var loader: DanmakuLoader? = null
    private var positionProvider: () -> Long = { 0L }
    // 每帧实时读播放器播放态，不缓存快照、不依赖外部事件同步。
    private var playingProvider: () -> Boolean = { false }
    private var needMore: (Long) -> Unit = {}
    private var lastPumpAt = 0L
    private var lastGeneration = -1L
    private var scheduleAnchorMs = 0L
    private var running = false
    // 诊断计数：确认 tick 是否仍在跑（不涨=被掐断）。
    private var diagnosticTickCount = 0L

    private val baseTextSize = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, textSizeSp, resources.displayMetrics
    )
    private val baseCrossMs = crossMs
    private var travelMs = crossMs
    private var maxRows = Int.MAX_VALUE
    private var colorMode = COLOR_MODE_DEFAULT
    private var mergeRepeat = true   // 默认开启；播放器绑定时会用 library.danmakuMergeRepeat 覆盖
    private var opacityAlpha = 255
    private var fontValue = DanmakuPrefs.FONT_DEFAULT
    private var speedValue = DanmakuPrefs.SPEED_DEFAULT
    private var blocked: (String) -> Boolean = { false }
    private val gapPx = 8f * resources.displayMetrics.density

    private var lineHeightPx = 1f
    private var lanes = 0

    // 烤字缓存：key 是文字 + 颜色；字号/描边宽度变了整体失效（updateMetrics 负责清）。
    private data class TextKey(val text: String, val color: Int)

    /**
     * 淘汰只从 map 移除，绝不 recycle()：位图可能仍被上一帧的 HWUI display list 引用，
     * 提前 recycle 会让 GPU 拿到已释放的 bitmap → 掉帧甚至 "using a recycled bitmap" 崩溃。
     * 交给 GC/LRU 自然回收，代价仅是内存略增。
     */
    private val textCache = object : LinkedHashMap<TextKey, Bitmap>(TEXT_CACHE_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TextKey, Bitmap>): Boolean =
            size > TEXT_CACHE_MAX
    }
    /**
     * ×N 后缀位图缓存。key 同为文字+颜色，但与正文分开且容量小：后缀就那么几种（×2..×N），
     * 递增动效每帧换的是已烤好的位图，绝不挤占正文缓存、绝不 recycle。
     */
    private val suffixCache = object : LinkedHashMap<TextKey, Bitmap>(SUFFIX_CACHE_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TextKey, Bitmap>): Boolean =
            size > SUFFIX_CACHE_MAX
    }
    /** 后缀文案，如 " ×3"；前置空格与正文留缝。 */
    private fun suffixLabel(n: Int) = " ×$n"
    /** 文本宽度只与文字本身有关（与颜色无关），跨重排复用，避免逐条 measureText。 */
    private val textWidthCache = HashMap<String, Float>()
    /** 位图与屏幕 1:1 绘制，不做缩放，所以不加 FILTER——插值只会拖慢且没有收益。 */
    private val bitmapPaint = Paint()
    private var cachedTextSize = 0f
    private var cachedStrokeWidth = 0f

    /** 当前这一集实际用到几条轨道；清屏只清到这里，比整块 lanes 省很多。 */
    private var contentRows = 0

    // ---- 驱动：Handler 无条件自维持 ----
    private val main = Handler(Looper.getMainLooper())
    private var tickerRunning = false
    private val tick = object : Runnable {
        override fun run() {
            if (!tickerRunning) return
            diagnosticTickCount++
            // 每帧/每 tick 实时刷新播放态：读的是当前 player，旋转重建后自动跟上。
            running = playingProvider()
            // 数据分批异步加载：代数增长（真的有新弹幕入库）就重排一次。
            // 不能用 buffered 净条数——缓冲触顶后加一条删一条，净数不变会漏掉新弹幕。
            val source = loader
            if (source != null) {
                val generation = source.loadGeneration
                if (generation != lastGeneration) {
                    lastGeneration = generation
                    reschedule()
                }
                val now = positionProvider().coerceAtLeast(0L)
                // 只维护当前位置附近的排程；播放较长视频时避免每次新窗口都重排整集。
                if (now < scheduleAnchorMs - travelMs || now > scheduleAnchorMs + SCHEDULE_AHEAD_MS - travelMs) {
                    scheduleAnchorMs = now
                    reschedule()
                }
                val wall = SystemClock.elapsedRealtime()
                if (now > 0L && wall - lastPumpAt > 1_000L) {
                    lastPumpAt = wall
                    needMore(now)
                }
                // 低频预热即将入场的弹幕位图，摊平 onDraw 首现时的烤字尖峰。
                prewarm(now)
            }
            // 即使暂停也定时画一帧静止弹幕。
            invalidate()
            // 续帧不看任何标志，不会因某帧 detach / loader 空 / bind 未重入而永久停摆。
            main.postDelayed(this, TICK_MS)
        }
    }

    init {
        isFocusable = false
        setWillNotDraw(false)
        // 覆盖层始终 VISIBLE，只靠 running 决定画不画。绝不用 GONE——GONE 的 view
        // 不执行 onDraw，漏一次 bind 就永久不画。
        visibility = VISIBLE
    }

    /**
     * 页面级激活，只在进出播放页时由 attachDanmaku/detachDanmaku 调用；
     * 旋转/切集/暂停都不碰它，驱动永不被时序掐断。
     */
    override fun activate(active: Boolean) {
        if (active) {
            if (tickerRunning) return
            tickerRunning = true
            main.removeCallbacks(tick)
            main.post(tick)
        } else {
            tickerRunning = false
            running = false
            main.removeCallbacks(tick)
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateMetrics()
        reschedule()
        invalidate()
    }

    private fun updateMetrics() {
        val textSize = baseTextSize * DanmakuPrefs.fontScale(fontValue)
        val strokeWidth = ceil(textSize / 12f).coerceAtLeast(1f)
        // 字号或描边一改，已烤好的位图就失真了，必须整体重烤。
        if (textSize != cachedTextSize || strokeWidth != cachedStrokeWidth) {
            clearTextCache()
            cachedTextSize = textSize
            cachedStrokeWidth = strokeWidth
        }
        fill.textSize = textSize
        outline.textSize = textSize
        outline.strokeWidth = strokeWidth
        fill.alpha = opacityAlpha
        outline.alpha = opacityAlpha
        travelMs = (baseCrossMs * DanmakuPrefs.speedScale(speedValue)).toLong().coerceAtLeast(1L)
        val metrics = fill.fontMetrics
        val textHeightPx = ceil(metrics.descent - metrics.ascent + outline.strokeWidth).coerceAtLeast(1f)
        lineHeightPx = maxOf(textHeightPx, textSize * 1.55f)
        val availableLanes = if (height <= 0) 0 else (height / lineHeightPx).toInt()
        lanes = availableLanes.coerceAtMost(maxRows).coerceAtLeast(0)
    }

    /**
     * 把已缓冲弹幕预排到轨道。每批新数据到来、偏好变化或尺寸变化时重排一次；
     * 算法从前往后确定性分配，前面弹幕的轨道不受后续追加影响，不会闪跳。
     */
    private fun reschedule() {
        val source = loader ?: return
        if (width <= 0 || travelMs <= 0 || lanes <= 0) return
        val anchor = positionProvider().coerceAtLeast(0L)
        scheduleAnchorMs = anchor
        // 左边界回退一个最大顺延量：轨道拥挤时弹幕会被推迟最多 MAX_DELAY_MS 才入场，
        // 若只取 anchor - travelMs，这些仍在本屏滚动的弹幕会被踢出候选 → 重排时突然消失/跳行。
        val from = (anchor - travelMs - MAX_DELAY_MS).coerceAtLeast(0L)
        val comments = source.between(from, anchor + SCHEDULE_AHEAD_MS)
        if (comments.isEmpty()) {
            scheduled = emptyList()
            return
        }
        val prepared = ArrayList<Prepared>(comments.size)
        for (comment in comments) {
            val label = DanmakuEmoji.display(comment.text).take(MAX_TEXT_CHARS)
            if (label.isBlank() || blocked(label)) continue
            prepared.add(Prepared(label, colorOf(comment), comment.offsetMs, 1))
        }
        prepared.sortBy { it.at }

        // 合并弹幕：同一文本在 10 秒窗口内的重复合并为一条，repeat 累加为条数 N。
        // 超过窗口的重复各显示各的；不开启时保持原样。
        // ×N 不进正文文本——正文位图 key 只含正文，跨重排复用；数字在绘制时按动效直接画。
        val effective: List<Prepared> = if (mergeRepeat) {
            val acc = ArrayList<Prepared>(prepared.size)
            val lastIdxByText = HashMap<String, Int>()
            for (item in prepared) {
                val idx = lastIdxByText[item.text]
                if (idx != null && item.at - acc[idx].at < DanmakuPrefs.MERGE_REPEAT_WINDOW_MS) {
                    acc[idx] = acc[idx].copy(repeat = acc[idx].repeat + 1)
                } else {
                    lastIdxByText[item.text] = acc.size
                    acc.add(item)
                }
            }
            acc
        } else {
            prepared
        }

        val lastOnLane = arrayOfNulls<Scheduled>(lanes)
        val clearanceMs = LongArray(lanes)
        val output = ArrayList<Scheduled>(effective.size)
        var maxLane = -1
        // 后缀最大宽度（" ×99"）只测一次缓存，用于轨道间距预留；数字位数再多也盖不住它。
        val suffixReserve = textWidthCache.getOrPut(SUFFIX_MEASURE_KEY) { fill.measureText(SUFFIX_MEASURE_TEXT) }
        for ((text, color, at, repeat) in effective) {
            // measureText 是 native 调用，同一文本（宽度与颜色无关）跨重排复用。
            val bodyWidthPx = textWidthCache.getOrPut(text) { fill.measureText(text) }
            if (bodyWidthPx <= 0f) continue
            // 有合并才给总宽加后缀预留，普通弹幕零额外开销。
            val widthPx = if (repeat > 1) bodyWidthPx + suffixReserve else bodyWidthPx
            val clearance = ceil(travelMs * (widthPx + gapPx) / (width + widthPx)).toLong()
                .coerceAtLeast(MIN_GAP_MS)
            var bestLane = 0
            var bestStart = Long.MAX_VALUE
            for (lane in 0 until lanes) {
                val prev = lastOnLane[lane]
                val earliest = if (prev == null) at
                else maxOf(at, prev.startMs + maxOf(clearanceMs[lane], clearance))
                if (earliest < bestStart) {
                    bestStart = earliest
                    bestLane = lane
                }
            }
            if (bestStart > at + MAX_DELAY_MS) continue
            val item = Scheduled(
                text, color, bestStart, bestStart + travelMs, bestLane,
                widthPx, bodyWidthPx, repeat, TextKey(text, color),
            )
            lastOnLane[bestLane] = item
            clearanceMs[bestLane] = clearance
            output.add(item)
            if (bestLane > maxLane) maxLane = bestLane
        }
        output.sortBy { it.startMs }
        scheduled = output
        if (maxLane >= 0) contentRows = maxOf(contentRows, maxLane + 1)
    }

    private fun colorOf(comment: Danmaku): Int = when {
        colorMode == COLOR_MODE_COLORFUL -> {
            val seed = if (comment.id.isNotEmpty()) comment.id.hashCode()
            else 31 * comment.offsetMs.hashCode() + comment.text.hashCode()
            COLORFUL_COLORS[Math.floorMod(seed, COLORFUL_COLORS.size)]
        }
        colorMode >= COLOR_MODE_FIRST -> COLOR_VALUES[colorMode - COLOR_MODE_FIRST]
        else -> comment.color ?: Color.WHITE
    }

    /** 二分：第一个 startMs > timeMs 的下标。scheduled 按 startMs 升序。 */
    private fun firstStartingAfter(timeMs: Long): Int {
        var low = 0
        var high = scheduled.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (scheduled[mid].startMs <= timeMs) low = mid + 1 else high = mid
        }
        return low
    }

    /**
     * 在普通 View 的 onDraw Canvas 上画一帧（HWUI 正常分发，不碰 EGL）。
     * [now] 每帧从播放器实时读取，保证一帧内所有弹幕位置用同一时间点。
     */
    private fun drawFrame(canvas: Canvas, now: Long) {
        if (width <= 0 || height <= 0) return

        val from = now - travelMs
        val first = firstStartingAfter(from)
        val end = firstStartingAfter(now)
        if (first >= end) return

        // 只裁不画底：普通 View 每帧由系统重建 display list，上一帧内容不会残留；
        // 绝不能 drawColor(CLEAR)——会打穿下层视频合成露出黑底。
        val rows = contentRows.coerceAtLeast(1)
        val clipBottom = (rows * lineHeightPx).coerceAtMost(height.toFloat())
        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), clipBottom)

        bitmapPaint.alpha = opacityAlpha
        val paint = if (opacityAlpha == 255) null else bitmapPaint
        for (i in first until end) {
            val item = scheduled[i]
            val x = item.xAt(now, width)
            val top = (item.lane * lineHeightPx).roundToInt().toFloat()
            canvas.drawBitmap(bitmapFor(item), x, top, paint)
            // ×N 递增动效：只多一次位图 blit（后缀走独立缓存），数字变化不触发重烤。
            // 普通弹幕 repeat=1 完全跳过，零额外开销。
            if (item.repeat > 1) {
                val n = item.repeatAt(now)
                canvas.drawBitmap(suffixBitmap(suffixLabel(n), item.color), x + item.bodyWidthPx, top, paint)
            }
        }
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        // 每帧实时读播放器进度（读的是当前 player 字段，旋转重建后自动指向新 player）。
        val now = positionProvider().coerceAtLeast(0L)
        // 绘制只看有无数据源，不检查 running：暂停时用不变的 currentPosition 画静止帧，
        // 弹幕停在暂停那一刻。
        if (loader != null) drawFrame(canvas, now)
        // 自持续：播放中且 attached 时按 vsync 连续绘制；暂停时靠 tick 的 500ms 兜底画静止帧。
        if (running && isAttachedToWindow) postInvalidateOnAnimation()
    }

    /**
     * 把一段文字烤成位图（描边 + 填充）。正文与 ×N 后缀共用，用局部 Paint 不碰共享的
     * fill/outline——预热与 onDraw 的烤字都不改共享状态，避免颜色/alpha 串台。
     * [widthHint] 传正文实测宽度；后缀传 0 让它按文字自身宽度测量。
     */
    private fun bakeText(text: String, color: Int, widthHint: Float = 0f): Bitmap {
        val stroke = cachedStrokeWidth
        val textPaint = Paint(fill)
        textPaint.color = color
        textPaint.alpha = 255
        val outlinePaint = Paint(outline)
        outlinePaint.alpha = 255
        val metrics = textPaint.fontMetrics
        val measured = if (widthHint > 0f) widthHint else textPaint.measureText(text)
        val width = ceil(measured + stroke).toInt().coerceAtLeast(1)
        val height = ceil(metrics.descent - metrics.ascent + stroke).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val baseline = -metrics.ascent + stroke / 2f
        canvas.drawText(text, stroke / 2f, baseline, outlinePaint)
        canvas.drawText(text, stroke / 2f, baseline, textPaint)
        return bitmap
    }

    /** 取（或烤）一句正文的位图；预热命中时这里是纯查表，不产生绘制开销。 */
    private fun bitmapFor(item: Scheduled): Bitmap =
        textCache[item.cacheKey] ?: bakeText(item.text, item.color, item.bodyWidthPx)
            .also { textCache[item.cacheKey] = it }

    /**
     * 取（或烤）×N 后缀位图。独立小缓存，key=文本+颜色；数字种类极少（×2..×N），
     * 递增动效每帧只是换一个已烤好的位图，避免在 60fps 路径里 drawText。
     */
    private fun suffixBitmap(label: String, color: Int): Bitmap {
        val key = TextKey(label, color)
        return suffixCache[key] ?: bakeText(label, color).also { suffixCache[key] = it }
    }

    /**
     * 在低频 tick 里预烤即将入场的弹幕，把 createBitmap + drawText 从 60fps 的
     * onDraw 关键路径挪走。只烤"当前在屏 + 未来 1 秒入场"的，避免首帧集中烤整集。
     */
    private fun prewarm(now: Long) {
        val horizon = now + PREWARM_AHEAD_MS
        for (item in scheduled) {
            if (item.endMs < now) continue
            if (item.startMs > horizon) break // scheduled 按 startMs 升序
            if (!textCache.containsKey(item.cacheKey)) {
                textCache[item.cacheKey] = bakeText(item.text, item.color, item.bodyWidthPx)
            }
            // 合并弹幕：把动效会用到的全部后缀提前烤好（×2..×N，数量极少），
            // 递增时纯查表，onDraw 全程零烤字。
            if (item.repeat > 1) {
                for (n in 2..item.repeat) suffixBitmap(suffixLabel(n), item.color)
            }
        }
    }

    /** 字号/描边变化会让位图与测得宽度都失真，整体重建；换集时也调用，尽早释放。 */
    private fun clearTextCache() {
        textCache.clear()
        suffixCache.clear()
        textWidthCache.clear()
    }

    // ---------------------------------------------------------------- 对外接口（保持兼容）

    override fun applyPrefs(opacityPct: Int, font: Int, speed: Int, rows: Int) {
        opacityAlpha = DanmakuPrefs.opacity(opacityPct) * 255 / 100
        fontValue = font
        speedValue = speed
        maxRows = DanmakuPrefs.rows(rows)
        updateMetrics()
        reschedule()
        invalidate()
    }

    override fun setColorMode(mode: Int) {
        val normalized = mode.coerceIn(COLOR_MODE_DEFAULT, COLOR_MODE_LAST)
        if (colorMode == normalized) return
        colorMode = normalized
        reschedule()
        invalidate()
    }

    override fun setMergeRepeat(enabled: Boolean) {
        if (mergeRepeat == enabled) return
        mergeRepeat = enabled
        reschedule()
        invalidate()
    }

    override fun setBlockedFilter(filter: (String) -> Boolean) {
        blocked = filter
        reschedule()
        invalidate()
    }

    /**
     * 只装载数据源与时钟，不触碰 tick——tick 由 view 生命周期独立驱动，
     * 与 bind/unbind 解耦，不受旋转重组时序影响。
     */
    override fun bind(
        loader: DanmakuLoader,
        position: () -> Long,
        needMore: (Long) -> Unit,
        playing: Boolean,
        playingProvider: () -> Boolean,
    ) {
        this.loader = loader
        positionProvider = position
        this.playingProvider = playingProvider
        this.needMore = needMore
        lastPumpAt = 0L
        lastGeneration = -1L
        scheduleAnchorMs = position().coerceAtLeast(0L)
        running = playingProvider()
        visibility = VISIBLE
        contentRows = 0
        updateMetrics()
        reschedule()
        needMore(position().coerceAtLeast(0L))
        invalidate()
        // 不碰 tick：驱动由页面级 activate 控制，与 bind/unbind 完全解耦。
    }

    /** 兼容保留：真正播放态每 tick 实时读 playingProvider；这里只做即时刷新，不控制节拍器。 */
    override fun setPlaybackActive(active: Boolean) {
        running = active
        invalidate()
    }

    /** 位置按绝对媒体时间计算，seek 后自然落到正确位置，无需清空。 */
    override fun seekTo(positionMs: Long) {
        lastPumpAt = 0L
        invalidate()
    }

    /**
     * 只清数据源，不停止 tick——tick 由页面级 activate 控制，旋转/切集都不碰。
     * 这样即便旋转/切集窗口里 unbind 与 bind 时序错位，驱动也不会被掐断。
     */
    override fun unbind() {
        running = false
        loader = null
        needMore = {}
        scheduled = emptyList()
        lastGeneration = -1L
        scheduleAnchorMs = 0L
        positionProvider = { 0L }
        contentRows = 0
        clearTextCache()
        // 不设 GONE：仅清空数据、running=false，tick 照常跑，重新 bind 后下一帧即恢复。
        invalidate()
    }

    override fun diagnostics(): String =
        "running=$running attached=$isAttachedToWindow " +
            "loader=${loader != null} buffered=${loader?.buffered ?: -1} " +
            "scheduled=${scheduled.size} ticks=$diagnosticTickCount vis=$visibility ticker=$tickerRunning"

    companion object {
        const val COLOR_MODE_DEFAULT = 0
        const val COLOR_MODE_COLORFUL = 1
        const val COLOR_MODE_FIRST = 2
        const val COLOR_MODE_LAST = COLOR_MODE_FIRST + 7
        val COLOR_NAMES = listOf("白色", "红色", "橙色", "黄色", "绿色", "青色", "蓝色", "紫色")
        private val COLOR_VALUES = intArrayOf(
            Color.WHITE,
            Color.rgb(255, 91, 98),
            Color.rgb(255, 157, 66),
            Color.rgb(255, 213, 74),
            Color.rgb(89, 217, 142),
            Color.rgb(77, 208, 225),
            Color.rgb(100, 169, 255),
            Color.rgb(199, 146, 234),
        )
        private val COLORFUL_COLORS = COLOR_VALUES.drop(1).toIntArray()
        /** ×N 递增：每个数字的停留时长。200ms 落在人眼识别数字变化的舒适区间，看得清又不拖沓。 */
        private const val REPEAT_STEP_MS = 200L
        /** 递增起点（行程百分比）。弹幕中心到屏幕正中是 50%，取 38% 即「快到中间」才开始跳，
         *  避免刚从右边缘出现的周边视觉区就跳——那时用户还没注意到，动效等于白做。 */
        private const val REPEAT_START_PCT = 38L
        /** 递增终点（行程百分比）。最晚此处跳到 ×N，留 10% 行程稳定展示最终值。 */
        private const val REPEAT_END_PCT = 90L
        /** 后缀位图缓存上限。种类极少（×2..×N × 颜色），给 64 足够且不挤占内存。 */
        private const val SUFFIX_CACHE_MAX = 64
        /** 后缀宽度预留的测量文本/缓存 key。key 带 NUL 前缀，绝不与真实弹幕文本撞。 */
        private const val SUFFIX_MEASURE_KEY = "\u0000suffix"
        private const val SUFFIX_MEASURE_TEXT = " ×99"
        /** 同轨道两条弹幕的最小入场间隔。 */
        private const val MIN_GAP_MS = 400L
        /** 轨道挤满时最多顺延多久，太久就丢弃，避免弹幕远离剧情。 */
        private const val MAX_DELAY_MS = 3_000L
        private const val MAX_TEXT_CHARS = 80
        /** tick 周期。 */
        private const val TICK_MS = 500L
        /** 预热窗口：预烤未来这段时间内将入场的弹幕位图。 */
        private const val PREWARM_AHEAD_MS = 1_000L
        /** Bound track scheduling to a rolling two-minute window plus currently visible tails. */
        private const val SCHEDULE_AHEAD_MS = 120_000L
        /**
         * 文字位图缓存条数。热门剧滚动窗口内的文本种类远超同屏可见数，缓存太小会在
         * onDraw 主线程频繁重烤、撞帧。放宽到 256 覆盖一个窗口的常见文本量；
         * 配合"只淘汰不 recycle"避免 recycled bitmap 与 display list 冲突。
         */
        private const val TEXT_CACHE_MAX = 256
    }
}
