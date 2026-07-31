package com.shohoz.printapp

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Shohoz Print App
 *
 * কাজ:
 * 1) agents.shohoz.com ওয়েবসাইট লোড করা (লগইন, টিকিট কনফার্ম - সব স্বাভাবিক ওয়েবসাইটের মতোই)
 * 2) যখন সাইট থেকে টিকিটের PDF ডাউনলোড হবে (ডাউনলোড লিংক/বাটনে ক্লিক করলে), সেটা automatic
 *    ধরে ফোনেই Termux-এ চলা লোকাল প্রিন্ট-সার্ভারে (127.0.0.1:8085) পাঠিয়ে প্রিন্ট করানো
 * 3) ম্যানুয়ালি কোনো PDF ফাইল বেছে নিয়েও প্রিন্ট করার অপশন
 *
 * প্রিন্টিং এর প্রকৃত USB/CAPT protocol হ্যান্ডলিং এই অ্যাপের ভেতরে নেই -
 * সেটা Termux এর ভেতরে চলা CUPS + captdriver করে। এই অ্যাপ শুধু PDF ফাইলটা
 * সেই লোকাল সার্ভারে পাঠিয়ে দেয়।
 */
class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var tvStatus: TextView
    private val client = OkHttpClient()

    private val PRINT_SERVER = "http://127.0.0.1:8085"
    private val SITE_URL = "https://agents.shohoz.com"

    private val pickPdfLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                try {
                    val bytes = contentResolver.openInputStream(uri)?.readBytes()
                    if (bytes != null) {
                        sendPdfToPrinter(bytes, "manual_pick.pdf")
                    } else {
                        setStatus("ফাইল পড়া যায়নি।")
                    }
                } catch (e: Exception) {
                    setStatus("ফাইল পড়ায় সমস্যা: ${e.message}")
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webview)
        tvStatus = findViewById(R.id.tvStatus)

        // কুকি/সেশন ঠিকমতো কাজ করার জন্য
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.databaseEnabled = true
        webView.settings.setSupportZoom(true)
        webView.settings.builtInZoomControls = true
        webView.settings.displayZoomControls = false

        // ওয়েবসাইটের JavaScript থেকে সরাসরি Android কোড কল করার সেতু।
        // সাইট যখন window.print() কল করবে, সেটা আসলে এই ব্রিজের মধ্য দিয়ে
        // আমাদের autoPrintCurrentPage() ফাংশনে চলে আসবে।
        webView.addJavascriptInterface(PrintBridge(), "AndroidPrint")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: android.webkit.WebResourceRequest?
            ): Boolean {
                // সব নেভিগেশন WebView এর ভেতরেই থাকুক (browser এ চলে না যাক)
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // পেজ লোড হওয়ার পর window.print() কে override করে দিচ্ছি,
                // যাতে সাইটের "Print" বাটন সিস্টেম প্রিন্ট ডায়ালগ না দেখিয়ে
                // সরাসরি আমাদের অ্যাপের auto-print কোড চালায়।
                view?.evaluateJavascript(
                    """
                    (function() {
                        window.print = function() {
                            if (window.AndroidPrint) {
                                window.AndroidPrint.triggerAutoPrint();
                            }
                        };
                    })();
                    """.trimIndent(),
                    null
                )
            }
        }

        // সাইট থেকে PDF/ফাইল ডাউনলোড ধরার জন্য (যদি Print বাটন সরাসরি ফাইল ডাউনলোড করায়)
        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            setStatus("ডাউনলোড শনাক্ত হয়েছে, প্রিন্টের জন্য পাঠানো হচ্ছে...")
            downloadAndPrint(url, userAgent)
        }

        webView.loadUrl(SITE_URL)

        findViewById<Button>(R.id.btnReload).setOnClickListener {
            webView.reload()
        }

        findViewById<Button>(R.id.btnPickPdf).setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/pdf"
            }
            pickPdfLauncher.launch(intent)
        }

        findViewById<Button>(R.id.btnCheckPrinter).setOnClickListener {
            checkPrinterServer()
        }

        // ফলব্যাক: যদি সাইটের Print বাটন window.print() না কল করে অন্য কিছু করে,
        // তাহলে ইউজার নিজে এই বাটন চেপে বর্তমান পেজটা সরাসরি প্রিন্টারে পাঠাতে পারবেন।
        findViewById<Button>(R.id.btnPrintPage).setOnClickListener {
            autoPrintCurrentPage()
        }
    }

    /** JavaScript থেকে কল করার জন্য ব্রিজ ক্লাস */
    inner class PrintBridge {
        @JavascriptInterface
        fun triggerAutoPrint() {
            runOnUiThread { autoPrintCurrentPage() }
        }
    }

    /**
     * WebView-তে বর্তমানে দেখানো পেজটাকে (টিকিট) সরাসরি PDF-এ রেন্ডার করে
     * কোনো সিস্টেম প্রিন্ট ডায়ালগ না দেখিয়ে সরাসরি লোকাল প্রিন্ট সার্ভারে পাঠায়।
     *
     * নোট: Android এর PrintDocumentAdapter.LayoutResultCallback/WriteResultCallback
     * ক্লাসদুটো অ্যাপ কোড থেকে সরাসরি তৈরি করা যায় না (এগুলো শুধু সিস্টেম প্রিন্ট
     * ফ্রেমওয়ার্কের জন্য সংরক্ষিত)। তাই এখানে বদলে WebView-এর কনটেন্ট সরাসরি একটা
     * Canvas/Bitmap-এ এঁকে, তারপর android.graphics.pdf.PdfDocument দিয়ে PDF বানানো হচ্ছে।
     */
    private fun autoPrintCurrentPage() {
        setStatus("টিকিট থেকে প্রিন্ট ফাইল তৈরি হচ্ছে...")
        webView.evaluateJavascript("document.documentElement.scrollHeight.toString()") { heightResult ->
            val cssHeight = heightResult?.trim('"')?.toDoubleOrNull() ?: 0.0
            val density = resources.displayMetrics.density
            val fullHeightPx = if (cssHeight > 0) (cssHeight * density).toInt() else webView.contentHeight
            runOnUiThread {
                renderWebViewToPdfAndSend(fullHeightPx)
            }
        }
    }

    private fun renderWebViewToPdfAndSend(fullHeightPx: Int) {
        val originalHeight = webView.layoutParams.height
        var bitmap: Bitmap? = null
        try {
            val width = webView.width
            val height = if (fullHeightPx > 0) fullHeightPx else webView.height

            if (width <= 0 || height <= 0) {
                setStatus("পেজ এখনো প্রস্তুত না, একটু পরে আবার চেষ্টা করুন।")
                return
            }

            // সম্পূর্ণ টিকিটের কনটেন্ট (শুধু স্ক্রিনে দেখা অংশ না) ধরার জন্য
            // WebView-কে সাময়িকভাবে পুরো কনটেন্টের সমান উঁচু করে মেপে আঁকা হচ্ছে।
            val lp = webView.layoutParams
            lp.height = height
            webView.layoutParams = lp
            webView.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            webView.layout(0, 0, width, height)

            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            webView.draw(canvas)
            bitmap = bmp

            val pdfDocument = PdfDocument()
            val pageInfo = PdfDocument.PageInfo.Builder(width, height, 1).create()
            val page = pdfDocument.startPage(pageInfo)
            page.canvas.drawBitmap(bmp, 0f, 0f, null)
            pdfDocument.finishPage(page)

            val jobName = "shohoz_ticket_${System.currentTimeMillis()}"
            val outFile = File(cacheDir, "$jobName.pdf")
            FileOutputStream(outFile).use { pdfDocument.writeTo(it) }
            pdfDocument.close()

            val bytes = outFile.readBytes()
            sendPdfToPrinter(bytes, "$jobName.pdf")
            outFile.delete()
        } catch (e: Exception) {
            setStatus("প্রিন্ট তৈরি ব্যর্থ: ${e.message}")
        } finally {
            bitmap?.recycle()
            // WebView-কে আগের (স্ক্রিনে দেখানো) উচ্চতায় ফিরিয়ে আনা হচ্ছে
            val lp = webView.layoutParams
            lp.height = originalHeight
            webView.layoutParams = lp
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    /** ওয়েবসাইট থেকে দেওয়া ডাউনলোড URL থেকে ফাইলটা ডাউনলোড করে প্রিন্ট সার্ভারে পাঠানো */
    private fun downloadAndPrint(url: String, userAgent: String?) {
        val cookie = CookieManager.getInstance().getCookie(url)
        val requestBuilder = Request.Builder().url(url)
        if (cookie != null) requestBuilder.addHeader("Cookie", cookie)
        if (userAgent != null) requestBuilder.addHeader("User-Agent", userAgent)

        client.newCall(requestBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread { setStatus("ডাউনলোড ব্যর্থ হয়েছে: ${e.message}") }
            }

            override fun onResponse(call: Call, response: Response) {
                val bytes = response.body?.bytes()
                if (bytes != null) {
                    sendPdfToPrinter(bytes, "ticket.pdf")
                } else {
                    runOnUiThread { setStatus("ডাউনলোড থেকে কোনো ডেটা পাওয়া যায়নি।") }
                }
            }
        })
    }

    /** লোকাল Termux প্রিন্ট-সার্ভারে PDF বাইট পাঠানো */
    private fun sendPdfToPrinter(bytes: ByteArray, filename: String) {
        setStatus("প্রিন্ট সার্ভারে পাঠানো হচ্ছে...")
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file", filename,
                bytes.toRequestBody("application/pdf".toMediaTypeOrNull())
            )
            .build()

        val request = Request.Builder()
            .url("$PRINT_SERVER/print")
            .post(body)
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    setStatus("প্রিন্ট সার্ভারে পৌঁছানো যায়নি। Termux-এ print_server.py চালু আছে কিনা দেখুন।\n(${e.message})")
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val msg = response.body?.string() ?: "কোনো রেসপন্স নেই"
                runOnUiThread {
                    if (response.isSuccessful) {
                        setStatus("প্রিন্ট জব পাঠানো হয়েছে ✅\n$msg")
                    } else {
                        setStatus("প্রিন্ট সার্ভার এরর: $msg")
                    }
                }
            }
        })
    }

    private fun checkPrinterServer() {
        setStatus("প্রিন্ট সার্ভার চেক করা হচ্ছে...")
        val request = Request.Builder().url("$PRINT_SERVER/status").get().build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread { setStatus("প্রিন্ট সার্ভার বন্ধ/অপ্রাপ্য: ${e.message}") }
            }

            override fun onResponse(call: Call, response: Response) {
                val msg = response.body?.string() ?: ""
                runOnUiThread { setStatus("প্রিন্ট সার্ভার স্ট্যাটাস: $msg") }
            }
        })
    }

    private fun setStatus(text: String) {
        runOnUiThread {
            tvStatus.text = text
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
        }
    }
}
