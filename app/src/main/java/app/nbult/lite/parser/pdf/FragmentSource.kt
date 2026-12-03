package app.nbult.lite.parser.pdf

/**
 * 取词源：把"这一页有哪些字、各自在哪"抽象成一个可替换的入口。
 *
 * 目前有两种实现：文本层（PDFBox 按词取）与识图（渲染后 ML Kit OCR）。
 * 几何层只吃 [TextFragment]，不关心字是读出来的还是认出来的 —— 这正是
 * 0.40.2 把"取词"从解析器里摘出来的目的。
 *
 * **接口刻意不是 suspend**：`PdfImporter.parse` 目前是非 suspend 的 `(ByteArray) -> ParseResult`
 * 函数类型，改成挂起会同时牵动 `NbuLiteApp.pdfParse`、`AppRoot` 与 `TimetableViewModel` 四处。
 * 所以 [OcrLayerSource] 内部仍用 `runBlocking`（跑在 IO 线程上，不卡主线程）。
 * 要彻底去掉它，等 0.40.3 把导入链路的类型一起改成 suspend。
 */
internal interface FragmentSource {

    /** 只用于日志："text" / "ocr"。 */
    val id: String

    /** 返回空列表表示这条路取不到字，由调用方决定要不要换源。 */
    fun extract(pdf: ByteArray): List<TextFragment>
}

/** 文本层：快、准、免费，但扫描件取不到。 */
internal class TextLayerSource(
    private val extractor: PdfTextExtractor,
    private val wordGapRatio: Float
) : FragmentSource {

    override val id: String = "text"

    override fun extract(pdf: ByteArray): List<TextFragment> = extractor.extract(pdf, wordGapRatio)
}

/** 识图：慢，但扫描件与图片型 PDF 只有它能读。 */
internal class OcrLayerSource(
    private val extractor: PdfOcrExtractor
) : FragmentSource {

    override val id: String = "ocr"

    override fun extract(pdf: ByteArray): List<TextFragment> =
        kotlinx.coroutines.runBlocking { extractor.extract(pdf) }
}
