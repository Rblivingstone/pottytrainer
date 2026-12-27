package app.pottytrainer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.pottytrainer.report.MonthlyAnalysis
import app.pottytrainer.report.ReportDocument
import java.io.FileOutputStream
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Monthly report, built on demand on this phone: the server only supplies
 * the month's entries; every calculation, chart and the PDF are made here.
 */
class ReportActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var pagesView: LinearLayout
    private lateinit var status: TextView
    private lateinit var monthLabel: TextView
    private lateinit var saveButton: Button
    private lateinit var printButton: Button
    private var month: YearMonth = YearMonth.now()
    private var document: ReportDocument? = null
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_report)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        pagesView = findViewById(R.id.report_pages)
        status = findViewById(R.id.report_status)
        monthLabel = findViewById(R.id.report_month)
        saveButton = findViewById(R.id.report_save)
        printButton = findViewById(R.id.report_print)
        savedInstanceState?.getString(KEY_MONTH)?.let { month = YearMonth.parse(it) }

        findViewById<ImageButton>(R.id.report_prev).setOnClickListener { month = month.minusMonths(1); load() }
        findViewById<ImageButton>(R.id.report_next).setOnClickListener {
            if (month < YearMonth.now()) { month = month.plusMonths(1); load() }
        }
        saveButton.setOnClickListener { save() }
        printButton.setOnClickListener { print() }
        load()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_MONTH, month.toString())
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun monthName(m: YearMonth) = m.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + m.year

    private fun load() {
        val target = month
        val gen = ++generation
        monthLabel.text = monthName(target)
        findViewById<View>(R.id.report_next).isEnabled = target < YearMonth.now()
        document = null
        saveButton.isEnabled = false
        printButton.isEnabled = false
        pagesView.removeAllViews()
        status.visibility = View.VISIBLE
        status.setText(R.string.report_building)
        val app = applicationContext
        worker.execute {
            val zone = ZoneId.systemDefault()
            val config = ServerConfig(app)
            val from = target.minusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() -
                (Cleanout.MAX_MS + 24 * 3_600_000L) // a clean-out that started before last month, and 48 h of history
            val to = target.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
            var note: String? = null
            val fetched = if (config.isConfigured) {
                runCatching { ApiClient(config.baseUrl, config.token, 30_000).listEvents(since = from, until = to, limit = 10_000) }
                    .getOrElse {
                        note = getString(R.string.report_offline)
                        emptyList()
                    }
            } else {
                note = getString(R.string.report_no_server)
                emptyList()
            }
            // Include this phone's not-yet-sent entries and edits.
            val events = EventLog(app).withOlder(fetched).filter { it.occurredAt in from until to }
            val result = runCatching {
                val analysis = MonthlyAnalysis(events, target, zone)
                val generated = java.time.ZonedDateTime.now(zone)
                    .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
                ReportDocument.build(analysis, generated, note)
            }
            main.post {
                if (isDestroyed || gen != generation) return@post
                result.onSuccess { show(it) }.onFailure {
                    status.text = getString(R.string.report_failed, it.message ?: it.javaClass.simpleName)
                }
            }
        }
    }

    private fun show(doc: ReportDocument) {
        document = doc
        status.visibility = View.GONE
        saveButton.isEnabled = true
        printButton.isEnabled = true
        val margin = (8 * resources.displayMetrics.density).toInt()
        for (i in doc.pages.indices) {
            pagesView.addView(PageView(this, doc, i), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(margin, margin, margin, 0) })
        }
    }

    private fun fileName() = "Potty report $month.pdf"

    private fun save() {
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/pdf").putExtra(Intent.EXTRA_TITLE, fileName()),
            REQUEST_SAVE,
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        val doc = document
        if (requestCode != REQUEST_SAVE || resultCode != RESULT_OK || uri == null || doc == null) return
        val app = applicationContext
        worker.execute {
            val ok = runCatching { app.contentResolver.openOutputStream(uri)!!.use { doc.writePdf(it) } }.isSuccess
            main.post {
                Toast.makeText(app, if (ok) R.string.report_saved else R.string.report_save_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun print() {
        val doc = document ?: return
        val name = fileName().removeSuffix(".pdf")
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal?,
                                  callback: LayoutResultCallback, extras: Bundle?) {
                if (cancel?.isCanceled == true) return callback.onLayoutCancelled()
                callback.onLayoutFinished(
                    PrintDocumentInfo.Builder("$name.pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(doc.pages.size).build(),
                    true,
                )
            }

            override fun onWrite(pages: Array<out PageRange>, destination: ParcelFileDescriptor,
                                 cancel: CancellationSignal?, callback: WriteResultCallback) {
                try {
                    FileOutputStream(destination.fileDescriptor).use { doc.writePdf(it) }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message)
                }
            }
        }
        getSystemService(PrintManager::class.java).print(name, adapter,
            PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.NA_LETTER).build())
    }

    /** One report page drawn as vector graphics, scaled to the screen width. */
    private class PageView(context: Context, val doc: ReportDocument, val index: Int) : View(context) {
        init {
            elevation = 3 * resources.displayMetrics.density
            setBackgroundColor(Color.WHITE)
            contentDescription = context.getString(R.string.report_page, index + 1)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            setMeasuredDimension(w, (w * ReportDocument.HEIGHT / ReportDocument.WIDTH).toInt())
        }

        override fun onDraw(canvas: Canvas) {
            val scale = width / ReportDocument.WIDTH
            canvas.save()
            canvas.scale(scale, scale)
            doc.draw(index, canvas)
            canvas.restore()
        }
    }

    companion object {
        private const val REQUEST_SAVE = 1
        private const val KEY_MONTH = "month"
    }
}
