package app.nbult.lite.parser.pdf

import app.nbult.lite.parser.ParsedSlot
import app.nbult.lite.parser.UnmatchedCell
import app.nbult.lite.parser.WeekParser
import app.nbult.lite.school.PdfTuning
import app.nbult.lite.util.AppLog

/**
 * 语义层：把格子文本变成课时。
 *
 * 只吃 [Cell]，不再碰坐标 —— 归列、行距、表格线都属于 [GridLocator]。
 * 这里做的事只有四件：正则匹配、周次解析、教师与地点拆分、一格多课切分。
 *
 * 拆开之后"改版式"和"改字段规则"是两件互不影响的事，这也是 0.40.3
 * 能把布局写成数据的先决条件。
 */
internal object CellInterpreter {

    /**
     * 当前线程生效的细参数。
     *
     * 与几何层各持一份、各自在入口 set：两边都用 `tuning`，但生命周期互不依赖，
     * 免得"几何层忘了 set"变成语义层的隐蔽 bug。
     */
    private val tuningLocal = ThreadLocal.withInitial { PdfTuning() }

    /** 场馆关键词。顺序有意义：`体育场馆` 要在 `场馆` 之前命中，否则会把「体育」切成教师。 */
    private val VENUE_WORDS = listOf("体育场馆", "体育馆", "场馆", "田径场", "教室")

    /** 文本里所有「[课号]」的位置，用来回溯课程起点。 */
    private val CODE_TAIL = Regex("\\[[^\\]]{0,12}\\]")

    fun interpret(cells: List<Cell>, params: PdfTableParams): InterpretResult {
        tuningLocal.set(params.tuning)
        try {
            val slots = mutableListOf<ParsedSlot>()
            val unmatched = mutableListOf<UnmatchedCell>()
            cells.forEach { cell ->
                slots.addAll(toSlots(cell.text, cell.day, params, cell.page, cell.top, unmatched))
            }
            return InterpretResult(slots, unmatched)
        } finally {
            tuningLocal.remove()
        }
    }

    /**
     * 一格可能有多门课。
     *
     * 中南民大的打印页里，周三 5-6 节同时排着「3-18 周(双)」与「5-20 周(单)」两门，
     * 用 `find` 只会取到第一门，第二门静默消失 —— 用户不会知道课表少了一节课。
     * 所以这里改成遍历**全部**匹配；对只有一门课的模板，行为与之前完全一致。
     */
    private fun toSlots(
        rawCellText: String,
        dayOfWeek: Int,
        params: PdfTableParams,
        page: Int,
        blockY: Float,
        unmatched: MutableList<UnmatchedCell>
    ): List<ParsedSlot> {
        // 归一化必须在正则之前：OCR 会把「号棱」认成「号楼」、把「—」当成连字符，
        // 这些字符肉眼几乎看不出差别，但正则一条都匹配不上
        val cellText = app.nbult.lite.parser.TextNormalizer.normalizeTimetable(rawCellText)
        val regex = params.cellRegex?.let { runCatching { Regex(it, RegexOption.DOT_MATCHES_ALL) }.getOrNull() }
            ?: return emptyList()
        if (!regex.containsMatchIn(cellText)) {
            // 匹配不上时把原文打出来：否则只会看到"少了几门课"，无从下手
            AppLog.log("Parse", "未匹配：周$dayOfWeek «${cellText.take(80)}»")
            unmatched.add(UnmatchedCell(page, dayOfWeek, blockY, cellText.take(200)))
            return emptyList()
        }
        val multi = params.layout.cells.multiCourse
        val chunks = if (multi.enabled) {
            splitByCourseAnchors(cellText, params.tuning.roomTailChars, multi.startMarker)
        } else {
            listOf(cellText)
        }
        val slots = chunks.mapNotNull { chunk ->
            regex.find(chunk)?.let { m -> toSlot(m, chunk, dayOfWeek, params) }
        }
        // 正则命中了却一个都没成课（周次解析失败、字段缺失）：同样要落进快照，
        // 否则"这一格看起来有课、导进来却不见了"仍然只能靠猜
        if (slots.isEmpty()) {
            AppLog.log("Parse", "未成课：周$dayOfWeek «${cellText.take(80)}»")
            unmatched.add(UnmatchedCell(page, dayOfWeek, blockY, cellText.take(200)))
        }
        return slots
    }

    /**
     * 把「一格多课」的长文本切成每门课一段。
     *
     * 文本长这样（无分隔符）：
     * `法律逻辑学[01]4-19周(第1-2节)教师01 15号楼15609 人工智能…[02]3-18周(双)(第5-6节)教师02 16号楼…`
     *
     * 每门课**只有一个**「(n-m 节)」标记，夹在课名之后、教师之前。所以：
     * ① 找出所有节次标记；
     * ② 每个标记向前回溯：最近的 `[课号]`，再往前一段中文 → 就是这门课的起点；
     * ③ 第 i 段 = [起点_i, 起点_{i+1})，最后一段到结尾。
     *
     * 这样不依赖分隔符，也不怕地点是中文（「模拟法庭」）。
     */
    private fun splitByCourseAnchors(
        cellText: String,
        roomTail: String,
        startMarker: String? = null
    ): List<String> {
        // 模板自己给了"课的起点"就用它：宁大那种「…,3-4节,」没有括号，
        // 按「(n-m节)」回溯压根找不到锚点，只能靠课类型前缀切
        if (!startMarker.isNullOrBlank()) {
            val starts = runCatching { Regex(startMarker).findAll(cellText).map { it.range.first }.toList() }
                .getOrDefault(emptyList())
            if (starts.size <= 1) return listOf(cellText)
            return starts.mapIndexed { i, start ->
                cellText.substring(start, starts.getOrNull(i + 1) ?: cellText.length)
            }.filter { it.isNotBlank() }
        }
        val markers = SECTION_MARKER.findAll(cellText).toList()
        if (markers.size <= 1) return listOf(cellText)

        val starts = markers.mapNotNull { m -> courseStartBefore(cellText, m.range.first, roomTail) }
        if (starts.size != markers.size) return listOf(cellText)   // 回溯失败就退回老路径

        return starts.mapIndexed { i, start ->
            val end = starts.getOrNull(i + 1) ?: cellText.length
            cellText.substring(start, end).trim()
        }.filter { it.isNotBlank() }
    }

    /** 从节次标记往前找「课名 + [课号]」的起点；找不到返回 null。 */
    private fun courseStartBefore(text: String, markerStart: Int, roomTail: String): Int? {
        val head = text.substring(0, markerStart)
        val code = CODE_TAIL.findAll(head).lastOrNull() ?: return null
        // 从 [课号] 往前吃，直到撞上数字或 ASCII 字母（那是上一门的教室/房间号）。
        // 括号必须算名字的一部分：「人工智能与计算思维(实验)」里 ')' 紧挨着 [课号]，
        // 把它当阻断字符会让回溯失败，整格退回单门解析 —— 第二门课就此消失。
        var i = code.range.first
        while (i > 0) {
            val c = text[i - 1]
            if (c.isDigit() || c in 'a'..'z' || c in 'A'..'Z') break
            // 房间后缀（楼/室/庭/场/馆）属于**上一门课**，继续往前吃会把
            // "号楼模拟法庭" 拼进下一门的课名里
            if (c in roomTail) break
            i--
        }
        while (i < code.range.first && text[i].isWhitespace()) i++
        return if (i < code.range.first) i else null
    }

    /**
     * 从正则尾部捞出地点。
     *
     * 匹配不上时**原样返回**：别的学校地点写法各异（`逸夫楼301`、`东区操场`），
     * 强行套这个模式会把它们清空 —— 湘潭那批用例就是这么挂的。
     */
    private fun extractRoom(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return text
        val tuning = tuningLocal.get()
        val hit = Regex(tuning.roomPattern).find(text)?.value?.trim()
        val room = if (hit.isNullOrEmpty()) text else hit
        // 「15号楼15512」后紧跟下一行的「1-3周」：先按"5 位房号 + 1 位数字 + -N"整段剪掉
        Regex(tuning.gluedWeek).find(room)?.let { return it.groups["num"]?.value ?: room }
        // 「15号楼155121-3」：后面的 `-3` 是下一行的周次被粘上来，房间号本身是 15512
        return Regex(tuning.trailingRange).find(room)?.let { m ->
            m.groups["num"]?.value ?: room
        } ?: room
    }

    /**
     * 场馆类地点没有门牌号，正则会把「体育场馆南湖田径场」整个算进教师。
     * 这里按场馆关键词把地点切出来：`桂裕龙体育场馆南湖田径场` → 教师 `桂裕龙`、地点 `体育场馆南湖田径场`。
     */
    private fun splitTeacherRoom(teacher: String, room: String): Pair<String, String> {
        val roomClean = extractRoom(room)
        if (roomClean.any { it.isDigit() }) return teacher to roomClean
        // 场馆类：`桂裕龙体育场馆南湖田径场` → 教师 `桂裕龙`、地点 `体育场馆南湖田径场`
        val combined = teacher + roomClean
        val idx = VENUE_WORDS.map { combined.indexOf(it) }.filter { it > 0 }.minOrNull()
        return if (idx == null) teacher to roomClean
        else combined.substring(0, idx).trim() to combined.substring(idx).trim()
    }

    /**
     * 去掉课名里混进来的房间前缀。
     *
     * 实测样例：`16号楼 S160211人工智能与计算思维(实验)` —— 上一门课的地点被并进了
     * 下一门的课名，因为两段文字在 PDF 里紧邻。
     */
    private fun sanitizeName(raw: String): String {
        val text = raw.trim()
        val idx = text.lastIndexOf("号楼")
        if (idx < 0 || idx + 2 >= text.length) return text
        val rest = text.substring(idx + 2).trimStart { c ->
            c.isDigit() || c == ' ' || (c.code < 128 && c.isLetter())
        }
        return if (rest.isBlank()) text else rest
    }

    private fun toSlot(
        m: MatchResult,
        cellText: String,
        dayOfWeek: Int,
        params: PdfTableParams
    ): ParsedSlot? {
        val name = sanitizeName(m.groups["name"]?.value.orEmpty())
        val start = m.groups["s1"]?.value?.toIntOrNull()
        val end = m.groups["s2"]?.value?.toIntOrNull()
        val weeks = m.groups["weeks"]?.value.orEmpty()
        if (name.isEmpty() || start == null || end == null) return null
        val mask = WeekParser.mask(weeks, params.weekSyntax) ?: return null
        val (teacherValue, roomValue) = splitTeacherRoom(
            m.groups["teacher"]?.value.orEmpty().trim(),
            m.groups["room"]?.value.orEmpty()
        )

        return ParsedSlot(
            name = name,
            // 房间号只取像房间的那一段：单元格尾部的周次/噪声会被并进来
            // （实测「15号楼155121-3」「10号楼10302李雄平」）。
            // 场馆类地点没有门牌号，还要把地点从教师尾部切出来。
            room = roomValue,
            teacher = teacherValue,
            dayOfWeek = dayOfWeek,
            startSection = start,
            endSection = end,
            weekMask = mask,
            raw = cellText,
            confidence = 0.9f,
            issues = emptyList(),
            // 只有声明了该组的模板才有性质（湘潭的模板没有），取不到就留空
            category = runCatching { m.groups["category"]?.value }.getOrNull()?.trim().orEmpty()
        )
    }
}
