package app.nbult.lite.parser.pdf

import android.content.Context
import app.nbult.lite.parser.ParseException
import app.nbult.lite.parser.ParseResult
import app.nbult.lite.school.SchoolRules
import app.nbult.lite.util.AppLog

/**
 * PDF 导入的入口：取词 → 归列 → 结果。
 *
 * 参数全部来自学校规则（`importer.pdf`），包括单元格正则与噪声词 ——
 * 换一所学校只改 JSON，不改这里。
 */
internal class PdfImporter(
    context: Context,
    private val rules: SchoolRules?
) {
    private val extractor = PdfTextExtractor(context)
    private val ocrExtractor = PdfOcrExtractor(context)

    fun parse(bytes: ByteArray): ParseResult {
        val pdf = rules?.importer?.pdf
            ?: throw ParseException("当前学校未配置 PDF 导入参数")

        if (pdf.cellRegex.isNullOrBlank()) {
            // 宁大这类不提供 PDF 课表的学校没有配单元格正则，此时不该假装在解析
            throw ParseException("当前学校未配置 PDF 导入规则")
        }

        // 取词源二选一：文本层优先；规则强制识图时直接走识图。
        // 两条路的坐标都会换算回 PDF 点空间，因此后面的列锚/行距/正则照用。
        val textSource = TextLayerSource(extractor, pdf.tuning.wordGapRatio)
        val ocrSource = OcrLayerSource(ocrExtractor)
        var source: FragmentSource = if (pdf.ocr) ocrSource else textSource
        var fragments = source.extract(bytes)
        if (fragments.isEmpty() && !pdf.ocr) {
            AppLog.log("Parse", "无可用文字层，改用识图")
            source = ocrSource
            fragments = source.extract(bytes)
        }
        AppLog.log(
            "Parse",
            "路由：取词源=${source.id} cellSource=${pdf.cellSource} multiCourse=${pdf.multiCourse} " +
                "groupByCourseCode=${pdf.groupByCourseCode} rowGap=${pdf.rowGapPt} " +
                "片段=${fragments.size}"
        )
        if (fragments.isEmpty()) {
            throw ParseException("这份 PDF 既没有文字层，识图也没读到内容，请换一份导出文件")
        }

        // TODO(矢量线)：Android 侧读取表格线还没接通 —— pdfbox-android 的图形引擎
        // 用的坐标系与桌面版不同，签名也不一样。算法本身已由夹具验证（见 ScmzuPdfFixtureTest），
        // 现在还靠文字聚类兜底。
        val pdfRules = emptyList<PdfRule>()

        if (pdf.layout != null) {
            // 迁移期两份写法可能并存：说清哪份生效，否则"改了没反应"根本无从查起
            AppLog.log("Parse", "版式来源=layout（旧字段已忽略）")
        }

        val result = PdfLayoutParser.parse(
            fragments,
            PdfTableParams(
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
                weekSyntax = rules?.weekSyntax ?: app.nbult.lite.parser.WeekSyntax(),
                layoutOverride = pdf.layout
            ),
            rules = pdfRules
        )
        // 续页会把同一门课再画一遍（宁大样本第 2 页整页只有一门课，与第 1 页末尾重复），
        // 不去重会在课表里叠两张一模一样的卡。键里带上教师与地点：同一天同一节的两门课
        // （例如两个实验室）不会被误并。
        val deduped = result.slots.distinctBy {
            listOf(
                it.name, it.dayOfWeek, it.startSection, it.endSection,
                it.weekMask, it.teacher, it.room
            )
        }
        if (deduped.size != result.slots.size) {
            AppLog.log("Parse", "去掉重复时段 ${result.slots.size - deduped.size} 条（续页重复绘制）")
        }
        DiagSnapshotStore.record(
            schoolId = rules?.id ?: "unknown",
            fragments = fragments,
            slots = deduped,
            unmatched = result.unmatched
        )
        if (deduped.isEmpty()) {
            throw ParseException("未识别的表格结构：没有取到任何课程")
        }
        // 逐条落日志：出问题时用户只要导出日志，就能看出是哪一格错了，
        // 不必再去猜"周一为什么是空的"
        deduped.take(24).forEach {
            AppLog.log(
                "Parse",
                "时段：周${it.dayOfWeek} ${it.startSection}-${it.endSection}节 " +
                    "${it.name} | 周次位图=${it.weekMask.toString(2)} | 教师=${it.teacher} | 地点=${it.room}"
            )
        }
        return result.copy(slots = deduped)
    }
}
