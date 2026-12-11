// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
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

    /** 滑动窗 rep 峰值：某文案在 10 秒窗内的最大重复数，及峰值窗口起点（刷屏发生时刻）。 */
    private data class RepPeak(val text: String, val color: Int, val peak: Int, val at: Long)

    /**
     * 焦点判定专用：按文案分组，用 10 秒【滑动】窗算重复峰值，对齐服务端/扫描侧 rep 口径。
     *
     * 与滚动合并（锚点窗）解耦的原因：锚点窗从组内第一条算起，窗口后半段的重复会被漏掉——
     * 实测同一文案服务端峰值 10、锚点窗只算 6，正好卡在 HOT_REPEAT_MIN 阈值上被漏判焦点。
     * 双指针滑动窗取真正峰值；每个文案只产出一个峰值（天然去重），at 取峰值窗起点，
     * 让焦点在刷屏最密集的时刻弹出。
     *
     * prepared 已按 at 升序，分组后组内仍保持升序，可直接双指针。
     */
    private fun repPeaks(prepared: List<Prepared>): List<RepPeak> {
        val byText = HashMap<String, MutableList<Prepared>>()
        for (item in prepared) byText.getOrPut(item.text) { ArrayList() }.add(item)
        val out = ArrayList<RepPeak>(byText.size)
        for ((text, group) in byText) {
            var peak = 0
            var peakAt = group[0].at
            var left = 0
            for (right in group.indices) {
                while (group[right].at - group[left].at >= DanmakuPrefs.MERGE_REPEAT_WINDOW_MS) left++
                val count = right - left + 1
                if (count > peak) {
                    peak = count
                    peakAt = group[left].at
                }
            }
            out.add(RepPeak(text, group[0].color, peak, peakAt))
        }
        return out
    }

    /**
     * 焦点弹幕：合并条数达到 [HOT_REPEAT_MIN] 的组，从滚动轨道里摘出来单独居中定格。
     * [holdMs] 是按倍数算好的定格时长，[color]/[text] 沿用合并组的正文与颜色。
     */
    private data class Hot(
        val text: String,
        val color: Int,
        val repeat: Int,
        val at: Long,
        val holdMs: Long,
        val cacheKey: TextKey,
    )

    /** 一个正在定格显示的焦点槽位：[hot] 内容、[startMs] 开始媒体时间、[slot] 屏幕槽位号。 */
    private data class HotSlot(val hot: Hot, val startMs: Long, val slot: Int)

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

    // ---- 焦点弹幕绘制资源：金边红底胶囊 + 放大文字，独立字号与缓存 ----
    private val hotFill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
    }
    private val hotOutline = Paint(hotFill).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = Color.BLACK
    }
    /**
     * 胶囊底：多套渐变配色，横向。同屏每条焦点按槽位取不同配色，避免千篇一律；
     * shader 在 updateMetrics 里按实测宽度逐套建。用数组而非单 Paint，保证同帧
     * 多条各自持有独立 Paint，淡出 alpha 不会互相串台。
     */
    private val hotCapsules = Array(HOT_PALETTE_COUNT) { Paint(Paint.ANTI_ALIAS_FLAG) }
    /** 胶囊描边：每套配色对应一个亮色边框。 */
    private val hotCapsuleBorders = Array(HOT_PALETTE_COUNT) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    }
    /** 焦点弹幕正文位图缓存（放大字号）；key=正文+颜色，与普通正文缓存分开。 */
    private val hotTextCache = object : LinkedHashMap<TextKey, Bitmap>(HOT_CACHE_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TextKey, Bitmap>): Boolean =
            size > HOT_CACHE_MAX
    }
    /**
     * 焦点弹幕 ×N 后缀位图缓存（放大字号）。递增动效每帧换的是已烤好的后缀位图，
     * 数字种类极少（×1..×N × 颜色），绝不挤占正文缓存、绝不逐帧烤字。
     */
    private val hotSuffixCache = object : LinkedHashMap<TextKey, Bitmap>(HOT_CACHE_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TextKey, Bitmap>): Boolean =
            size > HOT_CACHE_MAX
    }

    /** 当前这一集实际用到几条轨道；清屏只清到这里，比整块 lanes 省很多。 */
    private var contentRows = 0

    // ---- 焦点弹幕（≥×10 定格，最多同屏 HOT_MAX_SLOTS 条，分槽位环绕显示）----
    /** 待播队列：本排程窗口内所有热点组，按 at 升序；不占滚动轨道。 */
    private var hotQueue: List<Hot> = emptyList()
    /**
     * 已播水位线：记录已激活过的最后一条的媒体时间。用时间而非下标，重排/分批加载
     * 换了队列对象也不会把播过的焦点重新播一遍；seek 后退时由 seekTo 清零。
     */
    private var hotPlayedThroughMs = Long.MIN_VALUE
    /** 正在定格的槽位列表（0..HOT_MAX_SLOTS-1）；空列表表示当前没有焦点弹幕。 */
    private val hotSlots = ArrayList<HotSlot>(HOT_MAX_SLOTS)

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

        // 焦点弹幕：字号在正文基础上放大，描边按比例；胶囊渐变按实测高度居中铺满。
        val hotSize = textSize * HOT_TEXT_SCALE
        val hotStroke = ceil(hotSize / 12f).coerceAtLeast(1f)
        hotFill.textSize = hotSize
        hotOutline.textSize = hotSize
        hotOutline.strokeWidth = hotStroke
        hotFill.alpha = opacityAlpha
        hotOutline.alpha = opacityAlpha
        val gradientW = width.coerceAtLeast(1).toFloat()
        hotCapsuleBorders[0].strokeWidth = ceil(hotSize / 14f).coerceAtLeast(1.5f)
        // 逐套建渐变 shader 与描边色：三档色带 + 一个边框亮色，风格统一但色相各异。
        for (i in 0 until HOT_PALETTE_COUNT) {
            val c = HOT_PALETTES[i]
            hotCapsules[i].shader = LinearGradient(
                0f, 0f, gradientW, 0f,
                intArrayOf(c[0], c[1], c[2]),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
            )
            hotCapsules[i].alpha = opacityAlpha
            hotCapsuleBorders[i].color = c[3]
            hotCapsuleBorders[i].strokeWidth = ceil(hotSize / 14f).coerceAtLeast(1.5f)
            hotCapsuleBorders[i].alpha = opacityAlpha
        }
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

        // 焦点弹幕：用 10 秒滑动窗峰值（对齐服务端 rep）判定，与滚动合并解耦。
        // 原实现用锚点合并的 repeat 判焦点，会漏掉窗口后半段重复（峰值 10 只算 6），
        // 正好卡在阈值上漏判。现改为 repPeaks 的真实峰值，且每个文案只升一个焦点。
        // 这一步仍是「全量统计」的关键——峰值基于窗口内全部弹幕，不经过下面
        // 「轨道挤不下就 continue 丢弃」那道门，哪怕同屏只显示 2 行也照样统计。
        val peaks = repPeaks(prepared)
        val hotTexts = HashSet<String>()
        val hot = ArrayList<Hot>()
        for (rp in peaks) {
            if (rp.peak >= HOT_REPEAT_MIN) {
                hotTexts.add(rp.text)
                hot += Hot(rp.text, rp.color, rp.peak, rp.at, hotHoldMs(rp.peak), TextKey(rp.text, rp.color))
            }
        }
        // 升格为焦点的文案不再进滚动轨道，避免同一文案既定格又滚动重复。
        val scrolling = ArrayList<Prepared>(effective.size)
        for (p in effective) {
            if (p.text in hotTexts) continue
            scrolling += p
        }
        hot.sortBy { it.at }
        hotQueue = hot
        // 水位线未初始化时（首次 bind/切集），把当前时间之前已过期的焦点跳过，
        // 不补播历史热点。之后靠 advanceHot 推进水位线，重排不再改它。
        if (hotPlayedThroughMs == Long.MIN_VALUE) {
            for (h in hot) if (h.at + h.holdMs <= anchor) hotPlayedThroughMs = h.at
        }

        val lastOnLane = arrayOfNulls<Scheduled>(lanes)
        val clearanceMs = LongArray(lanes)
        val output = ArrayList<Scheduled>(scrolling.size)
        var maxLane = -1
        // 后缀最大宽度（" ×99"）只测一次缓存，用于轨道间距预留；数字位数再多也盖不住它。
        val suffixReserve = textWidthCache.getOrPut(SUFFIX_MEASURE_KEY) { fill.measureText(SUFFIX_MEASURE_TEXT) }
        for ((text, color, at, repeat) in scrolling) {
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

    /**
     * 焦点弹幕定格时长：随倍数增长，×10=2s、×20=3s、×30 起封顶 4s。
     * 每多 10 条加 1 秒，够把 N 看清又不长时间挡画面。
     */
    private fun hotHoldMs(repeat: Int): Long =
        (HOT_HOLD_BASE_MS + (repeat - HOT_REPEAT_MIN) / 10 * HOT_HOLD_STEP_MS)
            .coerceAtMost(HOT_HOLD_MAX_MS)

    /** 焦点槽位剩余定格时间比例（1→0），末尾 [HOT_FADE_MS] 内淡出。 */
    private fun hotFade(slot: HotSlot, now: Long): Float {
        val remain = slot.startMs + slot.hot.holdMs - now
        return if (remain >= HOT_FADE_MS) 1f else (remain.toFloat() / HOT_FADE_MS).coerceIn(0f, 1f)
    }

    /**
     * 推进焦点弹幕队列：最多同屏 [HOT_MAX_SLOTS] 条，分布在固定槽位上。
     * - 先把定格时间到（含淡出）的槽位释放；
     * - 只要还有空槽，就按 at 顺序把"已到播放时间"的焦点激活到空槽，天然并行；
     * - 同一时刻到来的多条焦点会一次占满多个槽位，形成"同时炸出"的效果；
     * - 用 at 水位线判断"播过没有"，重排/分批加载换队列对象也不会重播。
     */
    private fun advanceHot(now: Long) {
        // 1. 释放过期槽位（含淡出尾段）
        hotSlots.removeAll { slot -> now >= slot.startMs + slot.hot.holdMs }
        // 2. 有空槽就继续激活，直到无空槽或无到点焦点
        while (hotSlots.size < HOT_MAX_SLOTS) {
            var next: Hot? = null
            for (h in hotQueue) {
                if (h.at <= hotPlayedThroughMs) continue
                if (h.at > now) break
                next = h
                break
            }
            if (next == null) break
            hotPlayedThroughMs = next.at
            // 选一个当前没被占用的槽位号，按 0..N-1 优先填满上方/中间再填两侧
            val taken = HashSet<Int>(hotSlots.size)
            for (s in hotSlots) taken.add(s.slot)
            var free = 0
            while (free < HOT_MAX_SLOTS && taken.contains(free)) free++
            if (free >= HOT_MAX_SLOTS) break
            // 轻微错峰：同一批激活时按槽位号延迟一点点，避免四条完全同步弹出显得呆板
            val stagger = free * HOT_STAGGER_MS
            hotSlots.add(HotSlot(next, now + stagger, free))
        }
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
        advanceHot(now)

        val from = now - travelMs
        val first = firstStartingAfter(from)
        val end = firstStartingAfter(now)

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

        // 焦点弹幕画在滚动区之上、不受轨道 clip 限制：最多 4 条按固定槽位环绕定格。
        for (i in hotSlots.indices) {
            drawHot(canvas, hotSlots[i], now)
        }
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
     * 画一条焦点弹幕：按 [HotSlot.slot] 落在固定环绕槽位（上/左上/右上/左下/右下），
     * 金边红底胶囊 + 放大文字。为减少遮挡：胶囊降低不透明度、字号比原来收一档。
     * 出场用 [HOT_POP_MS] 毫秒做缩放弹出，定格期间 ×1→×N 加速递增，末尾淡出。
     * 胶囊按最终 ×N 宽度定宽，递增时只换右下角后缀位图，整条不抖、不位移。
     */
    private fun drawHot(canvas: Canvas, slot: HotSlot, now: Long) {
        val hot = slot.hot
        val fade = hotFade(slot, now)
        if (fade <= 0f) return
        val elapsed = now - slot.startMs
        if (elapsed < 0L) return // 错峰延迟未到，先不画

        val body = hotBodyBitmap(hot)
        // 胶囊按最终值定宽：递增时短数字右边留白、不把框顶来顶去，视觉重心稳定。
        val finalSuffix = hotSuffixBitmap(hot.repeat, hot.color)
        val padX = (hotFill.textSize * 0.5f).roundToInt()
        val padY = (hotFill.textSize * 0.28f).roundToInt()
        val capW = body.width + finalSuffix.width + padX * 2f
        val capH = maxOf(body.height, finalSuffix.height) + padY * 2f

        // 环绕槽位：先按槽位取锚点比例，再把胶囊中心对到锚点。整体限制在画面内。
        val ax = HOT_SLOT_ANCHORS[slot.slot % HOT_SLOT_ANCHORS.size]
        val centerX = width * ax.first
        val centerY = height * ax.second
        val left = (centerX - capW / 2f).coerceIn(0f, (width - capW).coerceAtLeast(0f))
        val top = (centerY - capH / 2f).coerceIn(0f, (height - capH).coerceAtLeast(0f))
        val radius = capH / 2f
        val rect = RectF(left, top, left + capW, top + capH)

        // 出场缩放：0.78→1.0，前 HOT_POP_MS 内 ease-out，之后恒 1。
        val pop = if (elapsed < HOT_POP_MS) {
            0.78f + 0.22f * (1f - (1f - elapsed.toFloat() / HOT_POP_MS) * (1f - elapsed.toFloat() / HOT_POP_MS))
        } else 1f
        val cx = left + capW / 2f
        val cy = top + capH / 2f
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(pop, pop)
        canvas.translate(-cx, -cy)

        // 按槽位取配色：同屏每条颜色不同；降低不透明度，画面主体不被"糊住"。
        val pi = slot.slot % HOT_PALETTE_COUNT
        val capsule = hotCapsules[pi]
        val border = hotCapsuleBorders[pi]
        val alpha = (opacityAlpha * fade * HOT_CAPSULE_ALPHA).toInt().coerceIn(0, 255)
        capsule.alpha = alpha
        border.alpha = alpha
        canvas.drawRoundRect(rect, radius, radius, capsule)
        canvas.drawRoundRect(rect, radius, radius, border)
        bitmapPaint.alpha = (opacityAlpha * fade).toInt().coerceIn(0, 255)
        canvas.drawBitmap(body, left + padX, top + padY, bitmapPaint)
        // ×N 加速递增：起步 ×1，当前数字后缀位图从缓存取，每帧只多一次 blit。
        val n = hotRepeatAt(now, slot)
        canvas.drawBitmap(
            hotSuffixBitmap(n, hot.color),
            left + padX + body.width,
            top + padY,
            bitmapPaint,
        )
        canvas.restore()
    }

    /**
     * 焦点弹幕 ×N 递增：按定格时间驱动，步长 [HOT_REPEAT_STEP_MS] 比滚动弹幕更短（加速），
     * N 太大时压缩步长以在定格时长内跳完；起步 ×1，递增到 ×N 后稳定展示到淡出。
     */
    private fun hotRepeatAt(now: Long, slot: HotSlot): Int {
        val hot = slot.hot
        if (hot.repeat <= 1) return hot.repeat
        val steps = hot.repeat - 1
        val elapsed = now - slot.startMs
        if (elapsed <= 0L) return 1
        val growMs = (steps * HOT_REPEAT_STEP_MS).coerceAtMost(hot.holdMs)
        if (elapsed >= growMs) return hot.repeat
        return 1 + (elapsed * steps / growMs).toInt().coerceIn(0, steps)
    }

    /** 焦点弹幕正文位图（放大字号，含描边）；独立缓存，跨重排复用。 */
    private fun hotBodyBitmap(hot: Hot): Bitmap =
        hotTextCache[hot.cacheKey] ?: bakeHot(hot.text, hot.color)
            .also { hotTextCache[hot.cacheKey] = it }

    /** 焦点弹幕 ×N 后缀位图（放大字号）；递增每帧换的是这张已烤好的位图。 */
    private fun hotSuffixBitmap(n: Int, color: Int): Bitmap {
        val label = suffixLabel(n)
        val key = TextKey(label, color)
        return hotSuffixCache[key] ?: bakeHot(label, color).also { hotSuffixCache[key] = it }
    }

    /** 用放大的 hotFill/hotOutline 烤字；局部 Paint 不碰共享状态。 */
    private fun bakeHot(text: String, color: Int): Bitmap {
        val stroke = hotOutline.strokeWidth
        val fill = Paint(hotFill).apply { this.color = color; alpha = 255 }
        val outline = Paint(hotOutline).apply { alpha = 255 }
        val metrics = fill.fontMetrics
        val w = ceil(fill.measureText(text) + stroke).toInt().coerceAtLeast(1)
        val h = ceil(metrics.descent - metrics.ascent + stroke).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val baseline = -metrics.ascent + stroke / 2f
        canvas.drawText(text, stroke / 2f, baseline, outline)
        canvas.drawText(text, stroke / 2f, baseline, fill)
        return bitmap
    }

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
        // 焦点弹幕：预热即将定格的热点的正文 + ×2..×N 全部后缀，
        // 递增时每帧只是换一张已烤好的后缀位图，onDraw 全程零烤字。
        for (hot in hotQueue) {
            if (hot.at > horizon) break
            hotBodyBitmap(hot)
            for (n in 1..hot.repeat) hotSuffixBitmap(n, hot.color)
        }
    }

    /** 清掉正在定格的焦点弹幕（切集/关开关时调用）。 */
    private fun resetHot() {
        hotQueue = emptyList()
        hotPlayedThroughMs = Long.MIN_VALUE
        hotSlots.clear()
    }

    /** 字号/描边变化会让位图与测得宽度都失真，整体重建；换集时也调用，尽早释放。 */
    private fun clearTextCache() {
        textCache.clear()
        suffixCache.clear()
        textWidthCache.clear()
        hotTextCache.clear()
        hotSuffixCache.clear()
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
        resetHot()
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
        resetHot()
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

    /** 位置按绝对媒体时间计算，seek 后自然落到正确位置。 */
    override fun seekTo(positionMs: Long) {
        lastPumpAt = 0L
        // 焦点弹幕按媒体时间播：水位线移到落点，落点之前的历史焦点不补播，
        // 落点之后的新焦点照常播（seek 前进后退都对，不会连播一串历史热点）。
        hotPlayedThroughMs = positionMs
        hotSlots.clear()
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
        resetHot()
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

        // ---- 焦点弹幕（≥×10 居中定格）----
        /** 升格为焦点弹幕的合并条数阈值。 */
        private const val HOT_REPEAT_MIN = 10
        /** 定格基准：×10=2 秒；每多 10 条加 1 秒，×30 起封顶 4 秒。 */
        private const val HOT_HOLD_BASE_MS = 2_000L
        private const val HOT_HOLD_STEP_MS = 1_000L
        private const val HOT_HOLD_MAX_MS = 4_000L
        /** 定格末尾这段做淡出。 */
        private const val HOT_FADE_MS = 500L
        /** 焦点字号放大倍数（相对普通弹幕）。 */
        private const val HOT_TEXT_SCALE = 1.5f
        /** 焦点弹幕最大同屏条数。 */
        private const val HOT_MAX_SLOTS = 4
        /** 同批激活的错峰间隔：按槽位号递增，避免多条完全同步弹出显呆板。 */
        private const val HOT_STAGGER_MS = 90L
        /** 出场缩放动画时长与起始缩放比。 */
        private const val HOT_POP_MS = 260L
        /** 胶囊不透明度系数（叠加在用户透明度上），进一步减少对画面主体的遮挡。 */
        private const val HOT_CAPSULE_ALPHA = 0.82f
        /**
         * 焦点槽位锚点（画面宽高的比例）：正上、左中、右中、下中，环绕排布让中央主体区空出。
         * 顺序即激活分配顺序，优先填满上方再填两侧、最后下方。
         */
        private val HOT_SLOT_ANCHORS = arrayOf(
            0.5f to 0.20f,   // 槽0：正上偏上
            0.16f to 0.44f,  // 槽1：左中
            0.84f to 0.44f,  // 槽2：右中
            0.5f to 0.70f,   // 槽3：下方偏下（不压最底部字幕）
        )
        /**
         * 焦点胶囊配色，每套 4 色：渐变深/中/亮 + 描边亮色。
         * 顺序对应槽位，同屏 4 条取不同色相；数量与槽位一致，保证互不重复。
         */
        private val HOT_PALETTES = arrayOf(
            intArrayOf(Color.rgb(150, 24, 34), Color.rgb(214, 74, 48), Color.rgb(232, 168, 96), Color.rgb(255, 215, 130)),   // 0 红金（原款）
            intArrayOf(Color.rgb(20, 60, 140), Color.rgb(36, 110, 190), Color.rgb(96, 180, 220), Color.rgb(170, 225, 255)),   // 1 蓝
            intArrayOf(Color.rgb(96, 28, 130), Color.rgb(150, 60, 180), Color.rgb(206, 132, 224), Color.rgb(240, 190, 255)),  // 2 紫
            intArrayOf(Color.rgb(12, 104, 84), Color.rgb(24, 158, 116), Color.rgb(104, 214, 168), Color.rgb(178, 255, 216)),  // 3 青绿
        )
        private const val HOT_PALETTE_COUNT = 4
        /** 焦点文字位图缓存上限。 */
        private const val HOT_CACHE_MAX = 48
        /** 焦点 ×N 递增步长：比滚动弹幕的 200ms 更短，峰值尽快出现。 */
        private const val HOT_REPEAT_STEP_MS = 90L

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
