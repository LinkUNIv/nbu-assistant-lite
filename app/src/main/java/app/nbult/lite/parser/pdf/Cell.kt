package app.nbult.lite.parser.pdf

/**
 * 几何层的产物：**哪一天的哪一格、原文是什么**。
 *
 * 只描述"格子"，不含任何语义判断 —— 有没有节次、是不是一门课、周次怎么解，
 * 全都在 [CellInterpreter] 里。这样 0.40.3 做布局声明化时，声明的东西只有几何，
 * 不必连正则一起改。
 */
internal data class Cell(
    /** 1..7，由列锚点算出。 */
    val day: Int,
    val page: Int,
    /** 该格在页面上的纵坐标；沿用全仓口径「y 越大越靠上」。 */
    val top: Float,
    val text: String,
    /**
     * 行首的节次提示（例如节次列写着「1-2节」）。
     *
     * 目前恒为 null：现有四校的节次都能从单元格正文里正则取到，还不需要它。
     * 字段先留着，0.40.3 的 `rows` 声明会往里填 —— 那时这张表才算真正"带着行信息"。
     */
    val sectionHint: Pair<Int, Int>? = null
)

/**
 * 定位结果。
 *
 * `warnings` 与 `viaLines` 都只用于诊断：前者是"这页没表头所以跳过"这类提示，
 * 后者说明这次走的是表格线切格还是文字聚类 —— 出问题时先看这一项就知道走了哪条路。
 */
internal data class LocateResult(
    val cells: List<Cell>,
    val warnings: List<String> = emptyList(),
    val viaLines: Boolean = false
)

/**
 * 「(1-2节)」与「(第 1-2 节)」都算节次标记。
 *
 * 湘潭写前者、中南民大写后者；只认一种会导致整份课表**一个格子都取不到**。
 * 几何层用它识别"名字前半截"与格子的分界，语义层用它切"一格多课"，
 * 所以放在这里共用，避免两处各写一份后悄悄漂移。
 */
internal val SECTION_MARKER = Regex("\\(\\s*(?:第)?\\s*\\d+\\s*(?:[-—~]\\s*\\d+\\s*)?节\\s*\\)")

/** 语义层的结果：成课的时段 + 没成的格子。 */
internal data class InterpretResult(
    val slots: List<app.nbult.lite.parser.ParsedSlot>,
    val unmatched: List<app.nbult.lite.parser.UnmatchedCell>
)
