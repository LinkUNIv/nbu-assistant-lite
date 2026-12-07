package app.nbult.lite.parser.pdf

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 版式声明的映射与等价性。
 *
 * 两组断言：
 * 1. **旧字段 → 新声明**必须逐条等价，尤其是两处优先级（课号优先于名字前缀、`center` 只认原样）；
 * 2. **同一份夹具、两种写法**必须解析出完全一样的结果 —— 这是"新字段表达能力够"的唯一证据。
 */
class LayoutSpecTest {

    private fun params(
        columnEdge: String = "header",
        cellSource: String = "text",
        groupByCourseCode: Boolean = false,
        namePrefixMerge: Boolean = false,
        multiCourse: Boolean = false,
        startMarker: String? = null
    ) = PdfTableParams(
        columnEdge = columnEdge,
        cellSource = cellSource,
        groupByCourseCode = groupByCourseCode,
        namePrefixMerge = namePrefixMerge,
        multiCourse = multiCourse,
        tuning = app.nbult.lite.school.PdfTuning(courseStartMarker = startMarker)
    )

    @Test
    fun `默认参数映射成默认声明`() {
        val spec = LayoutSpec.fromLegacy(params())
        assertEquals("星期", spec.columns.anchor)
        assertEquals(LayoutSpec.Edge.Left, spec.columns.edge)
        assertEquals(LayoutSpec.Cells.CellSource.Columns, spec.cells.source)
        assertEquals(LayoutSpec.Cells.Merge.None, spec.cells.merge)
        assertEquals(false, spec.cells.multiCourse.enabled)
        assertTrue(spec.region.clipLeft)
    }

    @Test
    fun `两个合并开关同时开时课号优先`() {
        // 中南民大同时写了 namePrefixMerge 与 groupByCourseCode，老代码里后者生效
        val spec = LayoutSpec.fromLegacy(params(groupByCourseCode = true, namePrefixMerge = true))
        assertEquals(LayoutSpec.Cells.Merge.CourseCode, spec.cells.merge)
        val onlyPrefix = LayoutSpec.fromLegacy(params(namePrefixMerge = true))
        assertEquals(LayoutSpec.Cells.Merge.NamePrefix, onlyPrefix.cells.merge)
    }

    @Test
    fun `列边界与切格方式按原值映射`() {
        assertEquals(LayoutSpec.Edge.Center, LayoutSpec.fromLegacy(params(columnEdge = "center")).columns.edge)
        // 拼错的取值必须落回 left，不能因为不认识就换成 center
        assertEquals(LayoutSpec.Edge.Left, LayoutSpec.fromLegacy(params(columnEdge = "Center ")).columns.edge)
        assertEquals(
            LayoutSpec.Cells.CellSource.Lines,
            LayoutSpec.fromLegacy(params(cellSource = "lines")).cells.source
        )
    }

    @Test
    fun `多课起点标记跟着 multiCourse 走`() {
        val spec = LayoutSpec.fromLegacy(params(multiCourse = true, startMarker = "【理论】"))
        assertTrue(spec.cells.multiCourse.enabled)
        assertEquals("【理论】", spec.cells.multiCourse.startMarker)
    }

    @Test
    fun `缺 layout 段返回 null 而不是空声明`() {
        assertNull(LayoutSpec.parse(null))
        // 空对象 = 全默认，与"不写这一段"不同：写了就代表要走新路径
        val empty = LayoutSpec.parse(JSONObject("{}"))
        assertEquals(LayoutSpec(), empty)
    }

    @Test
    fun `JSON 里的字段能覆盖默认`() {
        val json = JSONObject(
            """
            {
              "columns": {"anchor": "周", "edge": "center", "skipBareAnchor": false},
              "rows": {"gapPt": 12.5, "dropAboveHeader": true},
              "region": {"clipLeft": false, "noise": ["学时统计"]},
              "cells": {"merge": "courseCode", "multiCourse": {"enabled": true, "startMarker": "【"}}
            }
            """.trimIndent()
        )
        val spec = LayoutSpec.parse(json)!!
        assertEquals("周", spec.columns.anchor)
        assertEquals(LayoutSpec.Edge.Center, spec.columns.edge)
        assertEquals(false, spec.columns.skipBareAnchor)
        assertEquals(12.5f, spec.rows.gapPt)
        assertTrue(spec.rows.dropAboveHeader)
        assertEquals(false, spec.region.clipLeft)
        assertEquals(listOf("学时统计"), spec.region.noise)
        assertEquals(LayoutSpec.Cells.Merge.CourseCode, spec.cells.merge)
        assertEquals("【", spec.cells.multiCourse.startMarker)
    }

    @Test
    fun `宁大样本两种写法结果逐条一致`() {
        val legacy = PdfTableParams(
            columnAnchor = "星期",
            rowGapPt = 14f,
            headerPerPage = true,
            multiCourse = true,
            cellRegex = NBU_REGEX,
            tuning = app.nbult.lite.school.PdfTuning(
                courseStartMarker = "【(?:理论|实验|上机|实训|实践)】"
            )
        )
        val viaLayout = legacy.copy(
            layoutOverride = LayoutSpec.parse(
                JSONObject(
                    """
                    {
                      "columns": {"anchor": "星期"},
                      "rows": {"gapPt": 14, "headerPerPage": true},
                      "cells": {
                        "merge": "none",
                        "multiCourse": {"enabled": true, "startMarker": "【(?:理论|实验|上机|实训|实践)】"}
                      }
                    }
                    """.trimIndent()
                )
            )
        )
        assertSameSlots(legacy, viaLayout, "nbu_fragments.tsv")
    }

    @Test
    fun `湘大样本改写成声明后结果不变`() {
        val legacy = PdfTableParams(
            columnAnchor = "星期",
            rowGapPt = 14f,
            headerPerPage = true,
            namePrefixMerge = true,
            cellRegex = "^X-UNUSED$",
            noiseDrop = listOf("调查学时")
        )
        val viaLayout = legacy.copy(
            layoutOverride = LayoutSpec.parse(
                JSONObject(
                    """
                    {
                      "columns": {"anchor": "星期", "edge": "left"},
                      "rows": {"gapPt": 14, "headerPerPage": true},
                      "region": {"noise": ["调查学时"]},
                      "cells": {"merge": "namePrefix"}
                    }
                    """.trimIndent()
                )
            )
        )
        // 这条只比较几何结果：cellRegex 故意写成匹配不到，语义层两边都成不了课，
        // 差异只可能来自定位 —— 这正好单独验证了布局声明。
        assertSameSlots(legacy, viaLayout, "xtu_fragments.tsv")
    }

    private fun assertSameSlots(a: PdfTableParams, b: PdfTableParams, fixture: String) {
        val fragments = fragmentsOf(fixture)
        val left = PdfLayoutParser.parse(fragments, a)
        val right = PdfLayoutParser.parse(fragments, b)
        fun key(r: app.nbult.lite.parser.ParseResult) = r.slots.map {
            listOf(it.name, it.dayOfWeek, it.startSection, it.endSection, it.weekMask, it.room)
        }
        assertEquals("成课条数不同", left.slots.size, right.slots.size)
        assertEquals(key(left), key(right))
        assertEquals("未解析格数不同", left.unmatched.size, right.unmatched.size)
        // 未解析格子的原文也要一致：几何一变，切出来的整段文本就会跟着变
        assertEquals(
            left.unmatched.map { it.dayOfWeek to it.text },
            right.unmatched.map { it.dayOfWeek to it.text }
        )
    }

    private fun fragmentsOf(name: String): List<TextFragment> {
        val text = checkNotNull(javaClass.classLoader?.getResourceAsStream("pdf/$name")) {
            "找不到夹具 pdf/$name"
        }.bufferedReader().use { it.readText() }

        return text.lineSequence().filter { it.isNotBlank() }.map { line ->
            val parts = line.split('\t')
            TextFragment(
                page = parts[0].toInt(),
                x = parts[1].toFloat(),
                y = -parts[2].toFloat(),
                text = parts.drop(3).joinToString("\t")
            )
        }.toList()
    }

    private companion object {
        const val NBU_REGEX = "^(?:【(?<category>[^】]*)】)?" +
            "(?<name>[0-9A-Za-z]{5,12}-[^\\[［]+?)\\s*[\\[［](?<code>[^\\]］]{1,8})[\\]］]\\s*" +
            "(?<teacher>[^,，]*?(?:[,，][^,，]*?)*?)" +
            "(?<weeks>(?:[1-9]|1[0-9]|20)[-—~]\\d{1,2}周(?:[（(][单双][)）])?)" +
            ",星期(?<day>\\d),(?<s1>\\d+)-(?<s2>\\d+)节[,，]?" +
            "(?<room>.*)$"
    }
}
