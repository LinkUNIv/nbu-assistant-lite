package app.nbult.lite.parser.pdf

import app.nbult.lite.parser.ParseResult
import app.nbult.lite.school.SchoolRules
import app.nbult.lite.school.SchoolRulesResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 温州商学院：行式版式（没有顶部表头，星期标签纵向排在左列）。
 *
 * 这份夹具验证三件事，都是样本上量出来的坑：
 * 1. 星期标签**垂直居中**在当天块里，不能按标签切段；
 * 2. 节次**垂直居中**：一格排两门课时，`3-4` 在两门课中间，按"最近的节次"归属；
 * 3. 页眉（学年 / 张同学课表 / 学号）与课程行混排，靠 `region.rowRequires` 过滤。
 */
class WzbcFixtureTest {

    private fun rules(): SchoolRules {
        val json = checkNotNull(
            javaClass.classLoader?.getResourceAsStream("schools/wzbc_rules.json")
        ) { "找不到 schools/wzbc_rules.json" }.bufferedReader().use { it.readText() }
        return (SchoolRules.parse(json) as SchoolRulesResult.Ok).rules
    }

    /** 与 `PdfImporter` 里那段构造保持一致；这里只取解析需要的字段。 */
    private fun params(): PdfTableParams {
        val pdf = rules().importer.pdf!!
        return PdfTableParams(
            columnAnchor = pdf.columnAnchor,
            columnEdge = pdf.columnEdge,
            cellSource = pdf.cellSource,
            rowGapPt = pdf.rowGapPt,
            headerPerPage = pdf.headerPerPage,
            cellRegex = pdf.cellRegex,
            multiCourse = pdf.multiCourse,
            noiseDrop = pdf.noiseDrop,
            namePrefixMerge = pdf.namePrefixMerge,
            groupByCourseCode = pdf.groupByCourseCode,
            dropAboveHeader = pdf.dropAboveHeader,
            tuning = pdf.tuning,
            weekSyntax = rules().weekSyntax,
            layoutOverride = pdf.layout
        )
    }

    private fun fragments(): List<TextFragment> {
        val text = checkNotNull(javaClass.classLoader?.getResourceAsStream("pdf/wzbc_fragments.tsv")) {
            "找不到 pdf/wzbc_fragments.tsv"
        }.bufferedReader().use { it.readText() }

        return text.lineSequence().filter { it.isNotBlank() }.map { line ->
            val parts = line.split('\t')
            TextFragment(
                page = parts[0].toInt(),
                x = parts[1].toFloat(),
                // 夹具存的是自上而下的距离，解析器约定「y 越大越靠上」
                y = -parts[2].toFloat(),
                text = parts.drop(3).joinToString("\t")
            )
        }.toList()
    }

    private fun parse(): ParseResult = PdfLayoutParser.parse(fragments(), params())

    @Test
    fun `行式版式切出格子并按天归属`() {
        val located = GridLocator.locate(fragments(), params())
        // 样本是 4 天有课（周一至周四）＋周五到周日；至少 20 格，且星期落在 1..7
        assertTrue("格子太少：${located.cells.size}", located.cells.size >= 20)
        assertTrue(located.cells.all { it.day in 1..7 })
        assertTrue("没有周一的格子", located.cells.any { it.day == 1 })
        assertTrue("没有周日的格子", located.cells.any { it.day == 7 })
    }

    @Test
    fun `页眉不进入格子`() {
        val located = GridLocator.locate(fragments(), params())
        assertTrue(
            "页眉被当成课程：${located.cells.filter { it.text.contains("课表") }.map { it.text }}",
            located.cells.none { it.text.contains("课表") && !it.text.contains("周数") }
        )
    }

    @Test
    fun `节次居中也归属正确`() {
        val slots = parse().slots
        // 周一 1-2 实用英语写作 / 周二 3-4 两门跨文化商务沟通（同一节次排两门）
        assertTrue(
            "周一 1-2 的课没找对：${slots.filter { it.dayOfWeek == 1 }}",
            slots.any {
                it.dayOfWeek == 1 && it.startSection == 1 && it.endSection == 2 &&
                    it.name.contains("实用英语写作")
            }
        )
        val tue34 = slots.filter {
            it.dayOfWeek == 2 && it.startSection == 3 && it.endSection == 4 &&
                it.name.contains("跨文化商务沟通")
        }
        assertEquals("周二 3-4 应有两门（周次不同）", 2, tue34.size)
    }

    @Test
    fun `周次多段写法解析正确`() {
        val slots = parse().slots
        val culture = slots.first {
            it.name.contains("中国文化") && it.dayOfWeek == 2 && it.startSection == 5
        }
        // 1-3周(单),4-6周,8-16周 → 第 1、3 周有，第 2 周是双周没有，第 4 周起恢复，第 7 周空档
        assertTrue("第 1 周应上课", culture.weekMask and (1 shl 0) != 0)
        assertTrue("第 2 周不该上课（单周）", culture.weekMask and (1 shl 1) == 0)
        assertTrue("第 3 周应上课", culture.weekMask and (1 shl 2) != 0)
        assertTrue("第 4 周应上课", culture.weekMask and (1 shl 3) != 0)
        assertTrue("第 7 周不该上课", culture.weekMask and (1 shl 6) == 0)
        assertTrue("第 8 周应上课", culture.weekMask and (1 shl 7) != 0)
    }

    @Test
    fun `成课条数与地点教师抽取合理`() {
        val slots = parse().slots
        assertTrue("成课太少：${slots.size}", slots.size >= 20)
        val english = slots.first { it.name.contains("实用英语写作") && it.dayOfWeek == 1 }
        assertEquals("博雅楼-B202", english.room)
        assertEquals("杨愫愫", english.teacher)
        assertTrue("课名残留符号：${english.name}", !english.name.contains("★"))
    }
}
