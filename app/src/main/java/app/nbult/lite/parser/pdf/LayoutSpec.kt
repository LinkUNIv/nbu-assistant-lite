package app.nbult.lite.parser.pdf

import org.json.JSONObject

/**
 * 版式声明：**几何怎么切**，四个维度各管一件事。
 *
 * 0.40.3 之前这件事由 6 个互斥开关（`columnEdge` / `cellSource` / `groupByCourseCode` /
 * `namePrefixMerge` / `multiCourse` / `dropAboveHeader`）拼出来，而且开关之间有
 * **隐式优先级**（`groupByCourseCode` 为真时 `namePrefixMerge` 被忽略）。
 * 那种"靠代码顺序决定语义"的东西，资源包是表达不出来的 —— 所以这里改成数据。
 *
 * 语义（`cellRegex`、周次写法）**不在这里**：几何与语义分离是 0.40.2 定的边界，
 * 这一层只描述"格子从哪来"。
 */
internal data class LayoutSpec(
    /**
     * 版式的组织方式。
     *
     * - [Pattern.Grid]（默认）：顶部一行星期表头，下面 7 列网格 —— 四所现有学校都是这种；
     * - [Pattern.Daily]：没有顶部表头，`星期一…` 纵向排在左列、每天一段，
     *   段内是「节次｜课名｜详情」。温州商学院属于这种。
     */
    val pattern: Pattern = Pattern.Grid,
    val columns: Columns = Columns(),
    val rows: Rows = Rows(),
    val region: Region = Region(),
    val cells: Cells = Cells()
) {

    /** 列：从哪个文字认列，怎么判断归属。 */
    data class Columns(
        /** 表头锚：以它开头的片段，其 x 作为该列中心。 */
        val anchor: String = "星期",
        /** 列边界按左边缘还是文字中心算。 */
        val edge: Edge = Edge.Left,
        /**
         * 跳过与锚点**完全相等**的片段。
         *
         * 宁大模板左上角有一个单独的「星期」，它只是表头角标，不是某一列；
         * 算进去会让锚点整体多一个，所有课右移一天。
         */
        val skipBareAnchor: Boolean = true
    )

    enum class Edge { Left, Center }

    enum class Pattern { Grid, Daily }

    /** 行：怎么把同一列里的文字聚成一格。 */
    data class Rows(
        /** 同列相邻片段的 y 差超过它才算新格子。实测行距 12pt、格间距 15.5pt。 */
        val gapPt: Float = 14f,
        /** 同一视觉行里基线的抖动容差。 */
        val lineTolerance: Float = 3.5f,
        /** 续表页没有表头，要沿用上一页的锚点。 */
        val headerPerPage: Boolean = true,
        /** 丢掉表头之上的片段（页眉）。 */
        val dropAboveHeader: Boolean = false
    )

    /** 区域：哪些内容根本不属于表格。 */
    data class Region(
        /** 裁掉越过表格左边界的节次/时间前缀。 */
        val clipLeft: Boolean = true,
        /** 整段等于这些词就丢弃（学时统计之类）。 */
        val noise: List<String> = emptyList(),
        /**
         * 行式版式里"一行算不算课"的判据：该行必须有一段以它开头。
         *
         * 温商的页眉（学年、姓名课表、学号）与课程行混在一起，靠坐标分不开；
         * 课程行必有「周数:」这一段，页眉没有 —— 用它最省事。
         */
        val rowRequires: String = ""
    )

    /** 格：格子从哪来，格内怎么合并。 */
    data class Cells(
        /** 切格方式：靠文字聚类，还是靠 PDF 里画的表格线。 */
        val source: CellSource = CellSource.Columns,
        /** 格内合并：靠课号、靠节次标记回溯课名，或不合并。 */
        val merge: Merge = Merge.None,
        /** 课号正则，`merge = CourseCode` 时用。 */
        val courseCode: String = """\[[^\]]{1,8}\]""",
        /** 节次标记正则，`merge = NamePrefix` 时用来判断"名字前半截"从哪结束。 */
        val sectionMarker: String = "\\(\\s*(?:第)?\\s*\\d+\\s*(?:[-—~]\\s*\\d+\\s*)?节\\s*\\)",
        /** 一格多课怎么切。 */
        val multiCourse: MultiCourse = MultiCourse()
    ) {

        enum class CellSource { Columns, Lines }

        /** 三选一，互斥关系由类型表达，不再靠"谁先判断"的代码顺序。 */
        enum class Merge { None, NamePrefix, CourseCode }

        data class MultiCourse(
            val enabled: Boolean = false,
            /**
             * 课的起点标记（正则）。为空则按「(n-m节)」回溯；
             * 宁大那种「…,3-4节,」没有括号，只能靠课类型前缀切。
             */
            val startMarker: String? = null
        )
    }

    companion object {

        /**
         * 旧字段 → 新声明。
         *
         * **映射必须逐条等价**，否则老包的行为会悄悄变。两处有优先级，别写反：
         * - `groupByCourseCode` 优先于 `namePrefixMerge`（民大同时开了两个，代码里后者被忽略）；
         * - `columnEdge` 只认 `"center"`，其余一律 `left`（包括拼错的）。
         */
        fun fromLegacy(params: PdfTableParams): LayoutSpec = LayoutSpec(
            pattern = Pattern.Grid,
            columns = Columns(
                anchor = params.columnAnchor,
                edge = if (params.columnEdge == "center") Edge.Center else Edge.Left,
                skipBareAnchor = true
            ),
            rows = Rows(
                gapPt = params.rowGapPt,
                lineTolerance = params.tuning.lineTolerance,
                headerPerPage = params.headerPerPage,
                dropAboveHeader = params.dropAboveHeader
            ),
            region = Region(
                clipLeft = true,
                noise = params.noiseDrop
            ),
            cells = Cells(
                source = if (params.cellSource == "lines") Cells.CellSource.Lines else Cells.CellSource.Columns,
                merge = when {
                    params.groupByCourseCode -> Cells.Merge.CourseCode
                    params.namePrefixMerge -> Cells.Merge.NamePrefix
                    else -> Cells.Merge.None
                },
                courseCode = params.tuning.courseCode,
                sectionMarker = params.tuning.sectionMarker,
                multiCourse = Cells.MultiCourse(
                    enabled = params.multiCourse,
                    startMarker = params.tuning.courseStartMarker
                )
            )
        )

        /**
         * 从资源包里读 `layout` 段。缺字段一律取默认值 ——
         * 与"新增参数必须可选"的约定一致，旧包不写这一段就等价于全部默认。
         */
        fun parse(json: JSONObject?): LayoutSpec? {
            if (json == null) return null
            val columns = json.optJSONObject("columns")
            val rows = json.optJSONObject("rows")
            val region = json.optJSONObject("region")
            val cells = json.optJSONObject("cells")
            val multi = cells?.optJSONObject("multiCourse")

            return LayoutSpec(
                pattern = if (json.optString("pattern") == "daily") Pattern.Daily else Pattern.Grid,
                columns = Columns(
                    anchor = columns?.optString("anchor", "星期")?.takeIf { it.isNotBlank() } ?: "星期",
                    edge = if (columns?.optString("edge") == "center") Edge.Center else Edge.Left,
                    skipBareAnchor = columns?.optBoolean("skipBareAnchor", true) ?: true
                ),
                rows = Rows(
                    gapPt = rows?.optDouble("gapPt", 14.0)?.toFloat() ?: 14f,
                    lineTolerance = rows?.optDouble("lineTolerance", 3.5)?.toFloat() ?: 3.5f,
                    headerPerPage = rows?.optBoolean("headerPerPage", true) ?: true,
                    dropAboveHeader = rows?.optBoolean("dropAboveHeader", false) ?: false
                ),
                region = Region(
                    clipLeft = region?.optBoolean("clipLeft", true) ?: true,
                    noise = region?.optJSONArray("noise")?.let { array ->
                        (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
                    } ?: emptyList(),
                    rowRequires = region?.optString("rowRequires").orEmpty()
                ),
                cells = Cells(
                    source = if (cells?.optString("source") == "lines") {
                        Cells.CellSource.Lines
                    } else {
                        Cells.CellSource.Columns
                    },
                    merge = when (cells?.optString("merge")) {
                        "courseCode" -> Cells.Merge.CourseCode
                        "namePrefix" -> Cells.Merge.NamePrefix
                        else -> Cells.Merge.None
                    },
                    courseCode = cells?.optString("courseCode", """\[[^\]]{1,8}\]""")
                        ?.takeIf { it.isNotBlank() } ?: """\[[^\]]{1,8}\]""",
                    sectionMarker = cells?.optString("sectionMarker")
                        ?.takeIf { it.isNotBlank() }
                        ?: """\(\s*(?:第)?\s*\d+\s*(?:[-—~]\s*\d+\s*)?节\s*\)""",
                    multiCourse = Cells.MultiCourse(
                        enabled = multi?.optBoolean("enabled", false) ?: false,
                        startMarker = multi?.optString("startMarker")?.takeIf { it.isNotBlank() }
                    )
                )
            )
        }
    }
}
