package app.snotes

import android.content.ContentValues
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import java.io.IOException
import java.io.OutputStream
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Export of one note or of a whole category as a text file or a PDF.
 *
 * Exported files are NOT encrypted. They are written to Downloads/SecureNotes, and
 * the app asks for confirmation before it does that.
 */

enum class Kind { HEADING, TITLE, META, BODY, GAP, RULE }

/** One styled line of an export. The same lines make the text file and the PDF. */
class Line(val text: String, val kind: Kind)

class ExportItem(
    val category: String,
    val title: String,
    val amount: String,
    val body: String,
    val label: String?,
)

private fun now(context: Context): String {
    val lang = Lang.current(context)
    val kind = if (lang == Lang.FA) CalKind.JALALI else CalKind.GREGORIAN
    val time = SimpleDateFormat("HH:mm", Locale.US).format(Date())
    return Lang.localizeDigits(JalaliDate.display(JalaliDate.today(kind)) + " " + time, lang)
}

/** A file name made of letters, digits, spaces, dashes and underscores. */
fun safeName(text: String, fallback: String = "note"): String {
    val cleaned = text.trim()
        .map { if (it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_') it else '_' }
        .joinToString("")
        .trim()
        .take(60)
    return cleaned.ifEmpty { fallback }
}

fun buildNoteLines(context: Context, item: ExportItem): List<Line> {
    val out = ArrayList<Line>()
    out.add(Line(item.title.ifEmpty { context.getString(R.string.export_no_title) }, Kind.TITLE))
    out.add(Line(context.getString(R.string.export_category_line, Lang.isolate(item.category)), Kind.META))
    if (item.amount.isNotEmpty()) {
        out.add(Line(context.getString(R.string.export_amount_line, Lang.isolate(item.amount)), Kind.META))
    }
    item.label?.let { out.add(Line(it, Kind.META)) }
    if (item.body.isNotBlank()) {
        out.add(Line("", Kind.GAP))
        out.add(Line(item.body.trimEnd(), Kind.BODY))
    }
    out.add(Line("", Kind.GAP))
    out.add(Line(context.getString(R.string.export_exported_on, Lang.isolate(now(context))), Kind.META))
    return out
}

fun buildCategoryLines(context: Context, category: String, items: List<ExportItem>, money: Boolean): List<Line> {
    val out = ArrayList<Line>()
    out.add(Line(category.ifEmpty { context.getString(R.string.uncategorized) }, Kind.HEADING))
    val count = Lang.localizeDigits(items.size.toString(), Lang.current(context))
    val notesText = context.resources.getQuantityString(R.plurals.notes_count, items.size, count)
    out.add(
        Line(
            context.getString(R.string.export_category_meta, notesText, Lang.isolate(now(context))),
            Kind.META,
        ),
    )
    if (money) {
        var total = BigDecimal.ZERO
        var counted = 0
        for (item in items) {
            if (item.label != null) continue
            val amount = parseAmount(item.amount)
            if (amount != null) {
                total = total.add(amount)
                counted++
            }
        }
        out.add(
            Line(
                context.getString(R.string.export_total, Lang.isolate(formatAmount(total, Lang.current(context)))),
                Kind.TITLE,
            ),
        )
        if (counted < items.size) {
            val lang = Lang.current(context)
            val without = Lang.localizeDigits((items.size - counted).toString(), lang)
            val all = Lang.localizeDigits(items.size.toString(), lang)
            out.add(Line(context.getString(R.string.not_counted, without, all), Kind.META))
        }
    }
    for (item in items) {
        out.add(Line("", Kind.RULE))
        out.add(Line(item.title.ifEmpty { context.getString(R.string.export_no_title) }, Kind.TITLE))
        if (item.amount.isNotEmpty()) {
            out.add(Line(context.getString(R.string.export_amount_line, Lang.isolate(item.amount)), Kind.META))
        }
        item.label?.let { out.add(Line(it, Kind.META)) }
        if (item.body.isNotBlank()) {
            out.add(Line("", Kind.GAP))
            out.add(Line(item.body.trimEnd(), Kind.BODY))
        }
    }
    return out
}

private fun toText(lines: List<Line>): String {
    val sb = StringBuilder()
    for (line in lines) {
        when (line.kind) {
            Kind.GAP -> sb.append('\n')
            Kind.RULE -> sb.append("\n----------------------------------------\n")
            else -> sb.append(line.text).append('\n')
        }
    }
    return sb.toString()
}

private fun paintFor(kind: Kind): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = if (kind == Kind.META) Color.rgb(85, 85, 85) else Color.BLACK
    textSize = when (kind) {
        Kind.HEADING -> 22f
        Kind.TITLE -> 16f
        Kind.META -> 10f
        else -> 12f
    }
    if (kind == Kind.HEADING || kind == Kind.TITLE) typeface = Typeface.DEFAULT_BOLD
}

/** Lays the lines out on A4 pages. Persian and English paragraphs each get their own direction. */
private class PdfWriter(private val doc: PdfDocument, private val rtl: Boolean) {
    private val pageW = 595
    private val pageH = 842
    private val margin = 48
    private val width = pageW - 2 * margin

    private var page: PdfDocument.Page? = null
    private var canvas: Canvas? = null
    private var number = 0
    private var y = 0f

    private val rulePaint = Paint().apply {
        color = Color.rgb(170, 170, 170)
        strokeWidth = 0.7f
    }

    private fun newPage() {
        page?.let { doc.finishPage(it) }
        number++
        val p = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, number).create())
        page = p
        canvas = p.canvas
        y = margin.toFloat()
    }

    fun render(lines: List<Line>) {
        newPage()
        for (line in lines) {
            when (line.kind) {
                Kind.GAP -> y += 10f
                Kind.RULE -> {
                    if (y + 22f > pageH - margin) newPage()
                    val c = canvas ?: return
                    y += 8f
                    c.drawLine(margin.toFloat(), y, (pageW - margin).toFloat(), y, rulePaint)
                    y += 14f
                }
                else -> if (line.text.isNotEmpty()) drawText(line)
            }
        }
        page?.let { doc.finishPage(it) }
        page = null
    }

    private fun drawText(line: Line) {
        val paint = paintFor(line.kind)
        val layout = StaticLayout.Builder.obtain(line.text, 0, line.text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            // Interface lines (META) follow the app language; titles, headings and note
            // bodies are user text and follow their first strong character.
            .setTextDirection(
                if (rtl && line.kind == Kind.META) {
                    TextDirectionHeuristics.RTL
                } else {
                    TextDirectionHeuristics.FIRSTSTRONG_LTR
                },
            )
            .setLineSpacing(0f, 1.15f)
            .setIncludePad(false)
            .build()
        for (i in 0 until layout.lineCount) {
            val top = layout.getLineTop(i)
            val bottom = layout.getLineBottom(i)
            val height = (bottom - top).toFloat()
            if (y + height > pageH - margin) newPage()
            val c = canvas ?: return
            c.save()
            c.translate(margin.toFloat(), y - top)
            c.clipRect(0f, top.toFloat(), width.toFloat(), bottom.toFloat())
            layout.draw(c)
            c.restore()
            y += height
        }
        y += when (line.kind) {
            Kind.HEADING -> 4f
            Kind.TITLE, Kind.META -> 2f
            else -> 0f
        }
    }

}

private fun writePdf(out: OutputStream, lines: List<Line>, rtl: Boolean) {
    val doc = PdfDocument()
    try {
        PdfWriter(doc, rtl).render(lines)
        doc.writeTo(out)
    } finally {
        doc.close()
    }
}

/**
 * Writes the export to Downloads/SecureNotes (no storage permission is needed for this).
 * Returns the folder, for the message shown to the user.
 */
fun exportToDownloads(context: Context, baseName: String, pdf: Boolean, lines: List<Line>): String {
    val name = "$baseName.${if (pdf) "pdf" else "txt"}"
    val folder = Environment.DIRECTORY_DOWNLOADS + "/SecureNotes"
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name)
        put(MediaStore.Downloads.MIME_TYPE, if (pdf) "application/pdf" else "text/plain")
        put(MediaStore.Downloads.RELATIVE_PATH, folder)
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException(context.getString(R.string.export_err_create))
    try {
        val stream = resolver.openOutputStream(uri)
            ?: throw IOException(context.getString(R.string.export_err_open))
        stream.use { out ->
            if (pdf) {
                writePdf(out, lines, Lang.isRtl(Lang.current(context)))
            } else {
                out.write(toText(lines).toByteArray(Charsets.UTF_8))
            }
        }
        val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        resolver.update(uri, done, null, null)
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
    }
    return folder
}
