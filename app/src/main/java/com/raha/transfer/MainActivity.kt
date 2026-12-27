package com.raha.transfer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvIpDisplay: TextView
    private lateinit var ivQrCode: ImageView
    private lateinit var etTargetIp: EditText
    private var targetIp: String = ""
    private val PORT = 8888
    private var serverSocket: ServerSocket? = null

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    private val qrLauncher = registerForActivityResult(ScanContract()) { result ->
        if (result.contents != null) {
            val scanned = result.contents.trim()
            targetIp = scanned
            etTargetIp.setText(scanned)
            tvStatus.text = "✅ متصل شد به: $scanned — حالا دکمه ارسال فایل را بزنید"
        } else {
            tvStatus.text = "اسکن لغو شد. می‌توانید IP را دستی هم وارد کنید."
        }
    }

    private val pickFileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                val ip = etTargetIp.text.toString().trim().ifEmpty { targetIp }
                if (ip.isEmpty()) {
                    tvStatus.text = "⚠️ ابتدا کد QR را اسکن کنید یا IP گیرنده را وارد کنید!"
                } else {
                    targetIp = ip
                    sendFile(ip, uri)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvIpDisplay = findViewById(R.id.tvIpDisplay)
        ivQrCode = findViewById(R.id.ivQrCode)
        etTargetIp = findViewById(R.id.etTargetIp)

        checkAndRequestPermissions()

        findViewById<Button>(R.id.btnReceive).setOnClickListener {
            startReceiverServer()
        }

        findViewById<Button>(R.id.btnScanQr).setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                requestPermissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                tvStatus.text = "لطفاً مجوز دوربین را تایید کنید و دوباره اسکن را بزنید."
                return@setOnClickListener
            }
            val options = ScanOptions().apply {
                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                setPrompt("کد QR گوشی گیرنده را داخل کادر قرار دهید")
                setCameraId(0)
                setBeepEnabled(true)
                setBarcodeImageEnabled(false)
                setOrientationLocked(false)
            }
            qrLauncher.launch(options)
        }

        findViewById<Button>(R.id.btnConnectManual).setOnClickListener {
            val ip = etTargetIp.text.toString().trim()
            if (ip.isNotEmpty()) {
                targetIp = ip
                tvStatus.text = "✅ آدرس گیرنده تنظیم شد: $ip"
            } else {
                tvStatus.text = "لطفاً یک IP معتبر وارد کنید."
            }
        }

        findViewById<Button>(R.id.btnSend).setOnClickListener {
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            pickFileLauncher.launch(Intent.createChooser(intent, "انتخاب فایل برای ارسال"))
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

    private fun checkAndRequestPermissions() {
        val perms = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        requestPermissionLauncher.launch(perms.toTypedArray())
    }

    private fun setLanguage(code: String) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(code))
    }

    private fun getHotspotOrWifiIp(): String {
        val candidates = mutableListOf<String>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                val name = intf.name.lowercase()
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress ?: continue
                        if (name.contains("ap") || name.contains("wlan") || name.contains("softap")) {
                            return ip
                        }
                        if (ip.startsWith("192.168.") || ip.startsWith("10.")) {
                            candidates.add(ip)
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return candidates.firstOrNull() ?: "192.168.43.1"
    }

    private fun startReceiverServer() {
        val ip = getHotspotOrWifiIp()
        try {
            val encoder = BarcodeEncoder()
            val bitmap = encoder.encodeBitmap(ip, BarcodeFormat.QR_CODE, 480, 480)
            ivQrCode.setImageBitmap(bitmap)
            ivQrCode.visibility = View.VISIBLE
            tvIpDisplay.text = "IP گیرنده: $ip"
            tvIpDisplay.visibility = View.VISIBLE
            tvStatus.text = "⏳ در انتظار اتصال و دریافت فایل..."
        } catch (e: Exception) {
            tvStatus.text = "خطا در ساخت QR: ${e.message}"
        }

        try { serverSocket?.close() } catch (_: Exception) {}

        Thread {
            try {
                serverSocket = ServerSocket(PORT)
                while (!Thread.currentThread().isInterrupted) {
                    val client = serverSocket?.accept() ?: break
                    val dis = DataInputStream(BufferedInputStream(client.getInputStream()))
                    val fileName = dis.readUTF()
                    val fileSize = dis.readLong()
                    val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    if (!downloadDir.exists()) downloadDir.mkdirs()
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
                        tvStatus.text = "✅ دریافت کامل شد!\nذخیره در: Download/Raha_$fileName"
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (serverSocket?.isClosed == false) {
                        tvStatus.text = "وضعیت سرور: ${e.message}"
                    }
                }
            }
        }.start()
    }

    private fun sendFile(ip: String, uri: Uri) {
        tvStatus.text = "در حال ارسال سریع به $ip ..."
        Thread {
            try {
                var fileName = "file_${System.currentTimeMillis()}"
                var fileSize = 0L
                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (cursor.moveToFirst()) {
                        if (nameIndex >= 0 && !cursor.isNull(nameIndex)) fileName = cursor.getString(nameIndex)
                        if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) fileSize = cursor.getLong(sizeIndex)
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
                    tvStatus.text = "✅ فایل «$fileName» با موفقیت ارسال شد!"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvStatus.text = "❌ خطا در ارسال: ${e.message}\nمطمئن شوید گیرنده روی «دریافت» است."
                }
            }
        }.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        try { serverSocket?.close() } catch (_: Exception) {}
    }
}
