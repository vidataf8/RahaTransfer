package com.raha.transfer

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.integration.android.IntentIntegrator
import com.journeyapps.barcodescanner.BarcodeEncoder
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var ivQrCode: ImageView
    private var targetIp: String? = null
    private val PORT = 8888
    private var serverThread: Thread? = null

    private val pickFileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                val ip = targetIp
                if (ip.isNullOrEmpty()) {
                    tvStatus.text = "ابتدا کد QR گوشی گیرنده را اسکن کنید!"
                } else {
                    sendFile(ip, uri)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        ivQrCode = findViewById(R.id.ivQrCode)

        findViewById<Button>(R.id.btnSend).setOnClickListener {
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            pickFileLauncher.launch(Intent.createChooser(intent, "انتخاب فایل"))
        }

        findViewById<Button>(R.id.btnReceive).setOnClickListener {
            startReceiverServer()
        }

        findViewById<Button>(R.id.btnScanQr).setOnClickListener {
            val integrator = IntentIntegrator(this)
            integrator.setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
            integrator.setPrompt("کد QR گوشی گیرنده را اسکن کنید")
            integrator.setBeepEnabled(true)
            integrator.initiateScan()
        }

        findViewById<Button>(R.id.btnGuide).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.guide_title))
                .setMessage(getString(R.string.guide_body))
                .setPositiveButton("باشه", null)
                .show()
        }

        findViewById<Button>(R.id.btnContact).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.contact_title))
                .setMessage(getString(R.string.contact_body))
                .setPositiveButton("بستن", null)
                .show()
        }

        findViewById<Button>(R.id.btnLangFa).setOnClickListener { setLanguage("fa") }
        findViewById<Button>(R.id.btnLangEn).setOnClickListener { setLanguage("en") }
        findViewById<Button>(R.id.btnLangAr).setOnClickListener { setLanguage("ar") }
    }

    private fun setLanguage(code: String) {
        val locales = LocaleListCompat.forLanguageTags(code)
        AppCompatDelegate.setApplicationLocales(locales)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result != null) {
            if (result.contents != null) {
                targetIp = result.contents.trim()
                tvStatus.text = "متصل شد به: $targetIp — حالا دکمه ارسال فایل را بزنید"
            }
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    private fun getLocalIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr.hostAddress?.contains(":") == false) {
                        return addr.hostAddress ?: ""
                    }
                }
            }
        } catch (_: Exception) {}
        return "192.168.43.1"
    }

    private fun startReceiverServer() {
        val ip = getLocalIpAddress()
        try {
            val barcodeEncoder = BarcodeEncoder()
            val bitmap = barcodeEncoder.encodeBitmap(ip, BarcodeFormat.QR_CODE, 400, 400)
            ivQrCode.setImageBitmap(bitmap)
            ivQrCode.visibility = View.VISIBLE
            tvStatus.text = "آماده دریافت روی آدرس: $ip"
        } catch (e: Exception) {
            tvStatus.text = "خطا در ساخت QR: ${e.message}"
        }

        serverThread?.interrupt()
        serverThread = Thread {
            try {
                ServerSocket(PORT).use { serverSocket ->
                    val client = serverSocket.accept()
                    val dis = DataInputStream(BufferedInputStream(client.getInputStream()))
                    val fileName = dis.readUTF()
                    val fileSize = dis.readLong()
                    val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    val outFile = File(downloadDir, "Raha_$fileName")

                    FileOutputStream(outFile).use { fos ->
                        val bos = BufferedOutputStream(fos)
                        val buffer = ByteArray(64 * 1024)
                        var remaining = fileSize
                        while (remaining > 0) {
                            val read = dis.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                            if (read == -1) break
                            bos.write(buffer, 0, read)
                            remaining -= read
                        }
                        bos.flush()
                    }
                    client.close()
                    runOnUiThread {
                        tvStatus.text = "دریافت کامل شد! ذخیره در: Download/Raha_$fileName"
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvStatus.text = "وضعیت سرور: ${e.message}"
                }
            }
        }
        serverThread?.start()
    }

    private fun sendFile(ip: String, uri: Uri) {
        tvStatus.text = "در حال ارسال سریع..."
        Thread {
            try {
                var fileName = "file_${System.currentTimeMillis()}"
                var fileSize = 0L
                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (cursor.moveToFirst()) {
                        if (nameIndex >= 0) fileName = cursor.getString(nameIndex)
                        if (sizeIndex >= 0) fileSize = cursor.getLong(sizeIndex)
                    }
                }

                Socket(ip, PORT).use { socket ->
                    val dos = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                    dos.writeUTF(fileName)
                    dos.writeLong(fileSize)

                    contentResolver.openInputStream(uri)?.use { inputStream ->
                        val bis = BufferedInputStream(inputStream)
                        val buffer = ByteArray(64 * 1024)
                        var bytesRead: Int
                        while (bis.read(buffer).also { bytesRead = it } != -1) {
                            dos.write(buffer, 0, bytesRead)
                        }
                        dos.flush()
                    }
                }
                runOnUiThread {
                    tvStatus.text = "فایل «$fileName» با موفقیت ارسال شد!"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvStatus.text = "خطا در ارسال: ${e.message}"
                }
            }
        }.start()
    }
}
