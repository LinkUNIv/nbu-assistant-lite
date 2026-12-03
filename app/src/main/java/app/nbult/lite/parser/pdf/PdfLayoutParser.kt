package app.nbult.lite.parser.pdf

import app.nbult.lite.parser.ParseResult
import app.nbult.lite.parser.ParseSource
import app.nbult.lite.util.AppLog

/**
 * PDF 课表的解析门面。
 *
 * 这里只剩两行：**定位**（[GridLocator]）与**解释**（[CellInterpreter]）。
 * 0.40.2 之前它自己有 618 行，把"按坐标切格子"和"按正则造课时"混在一起，
 * 改一种版式必须同时理解坐标系与正则。
 *
 * 门面签名保持不变是有意的：`PdfImporter`、`SchoolSelfTest`、三份夹具测试
 * 都直接调它，改签名等于同时动三处调用点，而这版的目标只是拆分、不换接口。
 */
internal object PdfLayoutParser {

    fun parse(
        fragments: List<TextFragment>,
        params: PdfTableParams,
        rules: List<PdfRule> = emptyList()
    ): ParseResult {
        if (fragments.isEmpty()) return ParseResult.EMPTY

        val located = GridLocator.locate(fragments, params, rules)
        val interpreted = CellInterpreter.interpret(located.cells, params)

        // 三个数放在一行里：出问题时先看"卡在定位还是卡在解释"。
        // 定位 0 格 = 表头/列锚没认出来；定位有、成课 0 = 正则或周次不对。
        AppLog.log(
            "Parse",
            "定位 ${located.cells.size} 格 → 成课 ${interpreted.slots.size} 条 / " +
                "未解析 ${interpreted.unmatched.size}" + if (located.viaLines) "（表格线）" else ""
        )

        val source = if (interpreted.slots.isEmpty()) ParseSource.UNKNOWN else ParseSource.PDF_TABLE
        return ParseResult(source, interpreted.slots, located.warnings, interpreted.unmatched)
    }
}
