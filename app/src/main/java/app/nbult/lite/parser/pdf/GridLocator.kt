package app.nbult.lite.parser.pdf

import app.nbult.lite.school.PdfTuning
import app.nbult.lite.util.AppLog
import kotlin.math.abs
import kotlin.math.floor

/**
 * 几何层：把带坐标的文字片段还原成格子（[Cell]），**不判断语义**。
 *
 * 从这里往后才有"课"的概念。拆开的好处是双份的：几何能用构造数据测，
 * 语义能用同一批 `Cell` 测，两边互不牵制 —— 改版式不必顺带理解正则。
 *
 * 三条规则来自 `docs/parser/xtu-pdf.md`，都是踩过坑写的：
 * 1. 列按表头 x 分，且要回退半列宽（表头居中、正文左对齐）；
 * 2. 行不能用节次数字切 —— 一门课跨两行、单元格垂直居中，按数字切必然劈开；
 * 3. 表头过滤逐页判断 —— 续表页从页顶就是内容，固定 y 阈值会整页丢失。
 */
internal object GridLocator {

    private const val WEEKDAY_COUNT = 7

    /** 表格线判定：厚 ≤2.5pt、长 ≥15pt；更宽的就是底色块。 */
    private const val MAX_RULE_THICKNESS = 2.5f
    private const val MIN_RULE_LENGTH = 15f
    /** 双边框会造出 ~10pt 窄缝，低于这个宽/高的不算格子。 */
    private const val MIN_CELL_WIDTH = 20f
    private const val MIN_CELL_HEIGHT = 14f

    /** 判定「两个片段是否在同一视觉行」的 y 容差。 */
    private const val LINE_TOLERANCE = 3.5f

    /**
     * 当前线程生效的细参数。
     *
     * `clipToTableLeft` 这类辅助函数没有 `params`，逐个加参数会把调用链改得很长；
     * 而解析始终在单线程内完成，用 ThreadLocal 传一次即可。**locate 入口必须先 set**。
     */
    private val tuningLocal = ThreadLocal.withInitial { PdfTuning() }

    /**
     * 是不是"列锚"片段。
     *
     * 必须排除与锚点**完全相等**的那一格：宁大模板左上角有一个单独的「星期」，
     * 它只是表头角标，不是某一列。把它算进来会让锚点整体多一个，
     * 于是所有课都右移一天（周一被记成周二）—— 而且看上去"解析成功"，最难发现。
     */
    private fun TextFragment.isColumnAnchor(anchor: String, skipBare: Boolean): Boolean {
        val text = this.text.trim()
        if (!skipBare) return text.startsWith(anchor)
        return text.startsWith(anchor) && text != anchor
    }

    /**
     * 定位：片段 → 格子。
     *
     * 优先按表格线切（若规则声明了 `cellSource = lines` 且确实读到了线），
     * 切不出格子再退回"表头 + 行聚类"。两条路都产不出格子时返回空列表，
     * 由门面决定怎么报告 —— 这里不造 `ParseResult`。
     */
    fun locate(
        fragments: List<TextFragment>,
        params: PdfTableParams,
        rules: List<PdfRule> = emptyList()
    ): LocateResult {
        tuningLocal.set(params.tuning)
        try {
            val layout = params.layout
            if (layout.cells.source == LayoutSpec.Cells.CellSource.Lines && rules.isNotEmpty()) {
                locateByLines(fragments, rules, params)?.let { cells ->
                    return LocateResult(cells, emptyList(), viaLines = true)
                }
            }
            val warnings = mutableListOf<String>()
            val cells = locateByColumns(fragments, params, warnings)
            return LocateResult(cells, warnings)
        } finally {
            tuningLocal.remove()
        }
    }

    /** 按表头归列 +列内行聚类。 */
    private fun locateByColumns(
        fragments: List<TextFragment>,
        params: PdfTableParams,
        warnings: MutableList<String>
    ): List<Cell> {
        val layout = params.layout
        val cells = mutableListOf<Cell>()
        // 续表页没有表头：沿用上一页的列锚
        var anchors: List<Float> = emptyList()
        var anchorCenters: List<Float> = emptyList()
        var headerY = Float.POSITIVE_INFINITY

        fragments.groupBy { it.page }.toSortedMap().forEach { (page, items) ->
            val header = items.filter {
                it.isColumnAnchor(layout.columns.anchor, layout.columns.skipBareAnchor)
            }
            if (header.size >= 2) {
                val sortedHeader = header.sortedBy { it.x }
                anchors = sortedHeader.map { it.x }
                // 表头是**居中**文字：按中心归列时要用 x + 宽/2，
                // 但 header 模式的左边界仍按 x 算 —— 两套都留着，别互相干扰
                anchorCenters = sortedHeader.map { it.x + halfWidth(it) }
                // 表头之上的都是页眉（「报表打印页面」「XX 同学课表」），不能并进第一门课
                headerY = sortedHeader.maxOf { it.y }
            } else if (layout.rows.headerPerPage && anchors.isEmpty()) {
                warnings.add("第 ${page + 1} 页没有表头，且此前也没读到表头，该页跳过")
                AppLog.log("Parse", "第 ${page + 1} 页没有表头，且此前也没读到表头，该页跳过")
                return@forEach
            }
            if (anchors.size < 2) return@forEach

            val step = (anchors.last() - anchors.first()) / (anchors.size - 1).coerceAtLeast(1)
            if (step <= 0f) return@forEach
            // 表头居中、正文左对齐：列左边界要回退半个列宽
            val left = anchors.first() - step / 2f

            val rawBody = items.filter { f ->
                !f.text.trim().startsWith(layout.columns.anchor) &&
                    f.text.trim() !in layout.region.noise &&
                    (!layout.rows.dropAboveHeader || f.y < headerY - 1f)
            }
            // PDFBox 按**视觉行**取词：一行的起点若在「节次/时间」列，整段文字会从那里开始，
            // 中心点就落到星期一里，于是 "(08:00-08:45)  法律逻辑学[01]…" 被当成课名，
            // 后面缺教师与地点 → 正则不匹配 → 整门课丢掉（中南民大周一全空的成因）。
            // 处理：把越过表格左边界的前缀按字符宽度裁掉，剩下的部分重新归属。
            val body = if (layout.region.clipLeft) {
                rawBody.mapNotNull { f -> clipToTableLeft(f, left) }
            } else {
                rawBody
            }

            // 先归列，再在每列内按 y 聚类
            val useCenter = layout.columns.edge == LayoutSpec.Edge.Center
            val right = anchors.last() + step / 2f
            body.groupBy { f ->
                if (useCenter && anchorCenters.size == anchors.size) {
                    columnByCenter(f, anchorCenters, left, right)
                } else {
                    columnOf(f.x, left, step)
                }
            }.forEach { (column, columnItems) ->
                if (column !in 0 until WEEKDAY_COUNT) return@forEach
                // 课程名可能被行距阈值切到上一块（民政样本里名字两行相隔 13.5pt，
                // 而格子边界是 25.5pt，单靠阈值两边都不好过）。改成以「(n-m节)」行为锚点：
                // 前面那些不含节次的块是**这门课名字的前半截**，并进来再解析。
                if (layout.cells.merge == LayoutSpec.Cells.Merge.CourseCode) {
                    // 以课号为边界重新归组：无论行距多大，一门课的所有行都跟着它的课号走
                    mergeByCourseCode(
                        clusterRows(columnItems, layout.rows.gapPt, layout.rows.lineTolerance),
                        Regex(layout.cells.courseCode)
                    ).forEach { row ->
                        cells.add(Cell(column + 1, page, row.y, row.text))
                    }
                    return@forEach
                }
                if (layout.cells.merge != LayoutSpec.Cells.Merge.NamePrefix) {
                    clusterRows(columnItems, layout.rows.gapPt, layout.rows.lineTolerance).forEach { block ->
                        cells.add(Cell(column + 1, page, block.y, block.text))
                    }
                    return@forEach
                }
                val blocks = clusterRows(columnItems, layout.rows.gapPt, layout.rows.lineTolerance)
                // 只有"紧挨着"的前一块才算名字前半截；相隔一整个格子（约 25pt）的
                // 那是上一门课的尾巴，绝不能并进来
                val nearGap = layout.rows.gapPt * 1.6f
                var i = 0
                while (i < blocks.size) {
                    val marker = Regex(layout.cells.sectionMarker)
                    if (!hasSectionMarker(blocks[i].text, marker)) { i++; continue }
                    // 从锚点往回看：只有"挨着"的无节次块才是名字前半截
                    val parts = ArrayDeque<String>()
                    var refY = blocks[i].y
                    var j = i - 1
                    while (j >= 0 && !hasSectionMarker(blocks[j].text, marker) &&
                        abs(blocks[j].y - refY) <= nearGap
                    ) {
                        parts.addFirst(blocks[j].text)
                        refY = blocks[j].y
                        j--
                    }
                    val text = buildString {
                        parts.forEach { append(it) }
                        append(blocks[i].text)
                    }
                    cells.add(Cell(column + 1, page, blocks[i].y, text))
                    i++
                }
            }
        }
        return cells
    }

    /**
     * 按表格线切格。
     *
     * 中南民大的课表每门课画一个框，行高随跨节次数变化（44 / 51 / 82pt）。
     * 文字聚类用的行距是**一个全局常数**，不可能同时适配 1 节格与 3 节格；
     * 而格子边界 PDF 自己画了，读出来即可。
     *
     * 返回 null 表示"这条路径切不出东西"，由调用方退回列聚类。
     */
    private fun locateByLines(
        fragments: List<TextFragment>,
        rules: List<PdfRule>,
        params: PdfTableParams
    ): List<Cell>? {
        val usable = rules.filter { it.thickness <= MAX_RULE_THICKNESS && it.length >= MIN_RULE_LENGTH }
        if (usable.isEmpty()) return null
        val xs = clusterValues(usable.filter { it.isVertical }.map { (it.x1 + it.x2) / 2f })
        val ys = clusterValues(usable.filter { !it.isVertical }.map { (it.y1 + it.y2) / 2f })
        if (xs.size < 3 || ys.size < 3) return null

        val lefts = mutableListOf<Float>()
        val rights = mutableListOf<Float>()
        val tops = mutableListOf<Float>()
        val bottoms = mutableListOf<Float>()
        // ⚠️ ys 是升序（y 越大越靠上，所以数值上是"大"的在后）：top 取后一个、bottom 取前一个。
        // 反过来写会算出负高度，格子全被当成窄缝丢掉 —— 表现是"网格一个都没有、悄悄退回文字聚类"。
        for (jy in 0 until ys.size - 1) {
            val top = ys[jy + 1]
            val bottom = ys[jy]
            if (top - bottom < MIN_CELL_HEIGHT) continue
            for (ix in 0 until xs.size - 1) {
                val l = xs[ix]
                val r = xs[ix + 1]
                if (r - l < MIN_CELL_WIDTH) continue
                lefts.add(l); rights.add(r); tops.add(top); bottoms.add(bottom)
            }
        }
        if (lefts.isEmpty()) return null

        // 文字按**重叠面积最大**归格。按"起点在格内"会漏掉整行长文本
        // （长课名的起点常在左边界之外，实测 13 门只剩 4 条）。
        val bucket = Array(lefts.size) { mutableListOf<TextFragment>() }
        for (f in fragments) {
            val fRight = f.x + if (f.width > 0f) f.width else estimatedWidth(f.text)
            val fTop = f.y + 2f
            val fBottom = f.y - 12f
            var best = -1
            var bestArea = 0f
            for (i in lefts.indices) {
                val ox = minOf(fRight, rights[i]) - maxOf(f.x, lefts[i])
                if (ox <= 0f) continue
                val oy = minOf(fTop, tops[i]) - maxOf(fBottom, bottoms[i])
                if (oy <= 0f) continue
                val area = ox * oy
                if (area > bestArea) { bestArea = area; best = i }
            }
            if (best >= 0) bucket[best].add(f)
        }

        val layout = params.layout
        val anchors = fragments.filter {
            it.isColumnAnchor(layout.columns.anchor, layout.columns.skipBareAnchor)
        }.sortedBy { it.x }
        if (anchors.size < 2) return null

        val cells = mutableListOf<Cell>()
        for (i in lefts.indices) {
            val inside = bucket[i]
            if (inside.isEmpty()) continue
            val text = inside.sortedByDescending { it.y }.joinToString("") { it.text.trim() }
            if (!text.contains("周")) continue          // 节次列、表头、备注行都没有「周」
            val cx = (lefts[i] + rights[i]) / 2f
            val dayIndex = anchors.indices.minByOrNull { abs(anchors[it].x - cx) } ?: continue
            val cellPage = inside.firstOrNull()?.page ?: 0
            cells.add(Cell(dayIndex + 1, cellPage, tops[i], text))
        }
        if (cells.isEmpty()) return null
        AppLog.log("Parse", "按表格线定位：${xs.size - 1} 列 × ${ys.size - 1} 行 → ${cells.size} 格")
        return cells
    }

    /** 这一块里有没有「(1-2节)」这种节次标记 —— 有它才是格子的起点。 */
    private fun hasSectionMarker(text: String, marker: Regex = SECTION_MARKER): Boolean =
        marker.containsMatchIn(text)

    private fun columnOf(x: Float, left: Float, step: Float): Int = floor((x - left) / step).toInt()

    /**
     * 按文字中心就近归列。
     *
     * 正文常比表头更靠左（表头居中、正文左对齐），只按左边界整除会整体错列；
     * 用中心点比较更稳，但**必须给左右边界**：否则「节次」列（第1节 / 08:00~08:45）
     * 也会被算进星期一。
     */
    private fun columnByCenter(f: TextFragment, anchors: List<Float>, left: Float, right: Float): Int {
        val center = f.x + halfWidth(f)
        if (center < left || center > right) return -1
        return anchors.indices.minByOrNull { abs(anchors[it] - center) } ?: -1
    }

    /**
     * 裁掉越过表格左边界的文字前缀。
     *
     * 只对"起点在左边界之外"的片段生效；裁完为空就整段丢弃（那是纯节次列内容）。
     * 裁剪按**平均字宽**估算，允许偏一两个字 —— 后面的清洗会把残留的数字、括号、空格去掉。
     */
    private fun clipToTableLeft(f: TextFragment, left: Float): TextFragment? {
        // 只在「起点在表格左侧」且「开头确实像节次/时间」时才裁。
        // 早先按几何位置一刀切，把湘潭、民政那些起点略偏左的正文也裁了，测试立刻挂掉。
        if (f.x >= left - 1f) return f
        val trimmed = f.text.trimStart()
        val tuning = tuningLocal.get()
        val prefix = Regex(tuning.sectionTimePrefix).find(trimmed)
        if (prefix == null) {
            // 整段都是节次列内容（没有课程名）→ 丢弃；否则原样保留
            return if (Regex(tuning.sectionOnly).matches(trimmed)) null else f
        }
        val rest = trimmed.substring(prefix.range.last + 1).trim()
        if (rest.isEmpty()) return null
        return f.copy(x = left, text = rest)
    }

    /** 半个字宽：优先用真实宽度，没有就按字号估。 */
    private fun halfWidth(f: TextFragment): Float =
        (if (f.width > 0f) f.width else estimatedWidth(f.text)) / 2f

    /**
     * 同一列内按 y 从大到小排序，相邻片段 y 差超过阈值就断开。
     * 拼接时**不加分隔符**：中文换行处会切断词语（`信息科技大楼北-` + `401`）。
     */
    private fun clusterRows(
        items: List<TextFragment>,
        gap: Float,
        tolerance: Float = LINE_TOLERANCE
    ): List<RowBlock> {
        if (items.isEmpty()) return emptyList()
        // 同一视觉行里的片段 y 会差 1~2pt（基线对齐差异），直接按 y 排会把
        // "4-19周" 和 "(第1-2节)" 交错成 "(第1-24-19周节)"。
        // 所以先把 y 相近的归成一行，行内按 x 排，再按 y 从下往上拼。
        val rows = mutableListOf<MutableList<TextFragment>>()
        items.sortedByDescending { it.y }.forEach { fragment ->
            val row = rows.lastOrNull()
            if (row != null && abs(row.first().y - fragment.y) <= tolerance) row.add(fragment)
            else rows.add(mutableListOf(fragment))
        }
        val sorted = rows.flatMap { row -> row.sortedBy { it.x } }
        val blocks = mutableListOf<RowBlock>()
        val buffer = StringBuilder()
        var lastY: Float? = null
        var topY = 0f

        sorted.forEach { f ->
            val y = lastY
            if (y != null && abs(y - f.y) > gap) {
                if (buffer.isNotEmpty()) blocks.add(RowBlock(topY, buffer.toString()))
                buffer.setLength(0)
            }
            if (buffer.isEmpty()) topY = f.y
            buffer.append(f.text.trim())
            lastY = f.y
        }
        if (buffer.isNotEmpty()) blocks.add(RowBlock(topY, buffer.toString()))
        return blocks
    }

    /** 一「块」：同一格子内被 y 聚类到一起的若干行。 */
    private data class RowBlock(val y: Float, val text: String)

    /** 课号：`[01]`、`[04]` 这类。用它当课程边界比行距可靠得多。 */
    private val COURSE_CODE = Regex("""\[[^\]]{1,8}\]""")

    /**
     * 按课号把行块拼成"一门课"。
     *
     * 规则：遇到带课号的块就开新的一门，其后的块（哪怕隔得很远）都归它，
     * 直到下一个带课号的块出现。没有课号的块在开头时（页脚之类）单独成组。
     */
    private fun mergeByCourseCode(
        blocks: List<RowBlock>,
        codeRegex: Regex = COURSE_CODE
    ): List<RowBlock> {
        val out = mutableListOf<RowBlock>()
        val buffer = StringBuilder()
        var startY = 0f
        var started = false
        blocks.forEach { block ->
            val hasCode = codeRegex.containsMatchIn(block.text)
            if (hasCode && started) {
                out += RowBlock(startY, buffer.toString())
                buffer.clear()
            }
            // 新一门课的起点：y 取这门课第一块的坐标，未匹配时靠它定位
            if (buffer.isEmpty()) startY = block.y
            buffer.append(block.text)
            if (hasCode) started = true
        }
        if (buffer.isNotEmpty()) out += RowBlock(startY, buffer.toString())
        return out.filter { it.text.isNotBlank() }
    }

    /** 估算一行文字宽度：中文 12pt、其它 6pt。长文本的起点常在格左边界之外，必须算宽度。 */
    private fun estimatedWidth(text: String): Float =
        text.sumOf { c -> if (c.code > 0x2E80) 12.0 else 6.0 }.toFloat()

    /** 合并相距很近的线坐标（双边框、抗锯齿重叠）。 */
    private fun clusterValues(values: List<Float>, tolerance: Float = 2.5f): List<Float> {
        if (values.isEmpty()) return emptyList()
        val sorted = values.sorted()
        val out = mutableListOf<Float>()
        var start = sorted.first()
        var sum = 0f
        var count = 0
        for (v in sorted) {
            if (v - start > tolerance) {
                out.add(sum / count); start = v; sum = 0f; count = 0
            }
            sum += v; count++
        }
        out.add(sum / count)
        return out
    }
}
