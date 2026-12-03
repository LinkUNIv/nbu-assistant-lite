package app.nbult.lite.parser.pdf

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 几何层单独跑：同一份夹具，只验证"格子切得对不对"，不看语义。
 *
 * 这是 0.40.2 拆分的保险丝 —— 定位结果一旦变了，说明重构顺手改了行为。
 * 语义侧仍由 `NbuPdfFixtureTest` / `XtuPdfFixtureTest` / `ScmzuPdfFixtureTest` 兜着。
 */
class GridLocatorTest {

    private val params = PdfTableParams(
        columnAnchor = "星期",
        rowGapPt = 14f,
        headerPerPage = true,
        multiCourse = true,
        cellRegex = "^(?:【(?<category>[^】]*)】)?" +
            "(?<name>[0-9A-Za-z]{5,12}-[^\\[［]+?)\\s*[\\[［](?<code>[^\\]］]{1,8})[\\]］]\\s*" +
            "(?<teacher>[^,，]*?(?:[,，][^,，]*?)*?)" +
            "(?<weeks>(?:[1-9]|1[0-9]|20)[-—~]\\d{1,2}周(?:[（(][单双][)）])?)" +
            ",星期(?<day>\\d),(?<s1>\\d+)-(?<s2>\\d+)节[,，]?" +
            "(?<room>.*)$",
        tuning = app.nbult.lite.school.PdfTuning(
            courseStartMarker = "【(?:理论|实验|上机|实训|实践)】"
        )
    )

    private fun fragmentsOf(name: String): List<TextFragment> {
        val text = checkNotNull(javaClass.classLoader?.getResourceAsStream("pdf/$name")) {
            "找不到夹具 pdf/$name"
        }.bufferedReader().use { it.readText() }

        return text.lineSequence().filter { it.isNotBlank() }.map { line ->
            val parts = line.split('\t')
            TextFragment(
                page = parts[0].toInt(),
                x = parts[1].toFloat(),
                // 夹具存的是自上而下的 y，与解析器约定（越大越靠上）相反
                y = -parts[2].toFloat(),
                text = parts.drop(3).joinToString("\t")
            )
        }.toList()
    }

    @Test
    fun `宁大样本切出至少 18 个格子且分布在周一到周五`() {
        val located = GridLocator.locate(fragmentsOf("nbu_fragments.tsv"), params)
        assertTrue("格子数偏少：${located.cells.size}", located.cells.size >= 18)
        assertTrue("出现了非法星期：${located.cells.map { it.day }.distinct()}", located.cells.all { it.day in 1..7 })
        assertTrue("没有周一的格子，可能列锚算错了", located.cells.any { it.day == 1 })
        assertTrue("没有周三的格子", located.cells.any { it.day == 3 })
    }

    @Test
    fun `格子带上了星期与原文`() {
        val cells = GridLocator.locate(fragmentsOf("nbu_fragments.tsv"), params).cells
        // 概率统计A 在样本里排了周二 3-4 与周四 5-6，定位层必须落在正确的那一天
        assertTrue(
            "概率统计A 没落在周二：${cells.filter { it.text.contains("概率统计A") }.map { it.day }}",
            cells.any { it.day == 2 && it.text.contains("概率统计A") }
        )
    }

    @Test
    fun `页眉不当成课程丢弃_交由语义层处理`() {
        // 定位层不做语义判断：页眉、学号这些"看着不是课"的格子照样产出，
        // 由 CellInterpreter 记为 unmatched —— 这样快照里才看得到它们。
        val cells = GridLocator.locate(fragmentsOf("nbu_fragments.tsv"), params).cells
        assertTrue("页眉被定位层吃掉了", cells.any { it.text.contains("学年") || it.text.contains("学期课表") })
    }
}
