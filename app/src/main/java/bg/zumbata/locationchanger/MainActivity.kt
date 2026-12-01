package bg.zumbata.locationchanger

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val intervals = listOf("30 seconds" to 30, "60 seconds" to 60, "2 minutes" to 120, "5 minutes" to 300)
    private val pickCsv = 10
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var info: TextView
    private lateinit var statusView: TextView
    private lateinit var spinner: Spinner
    private lateinit var startAt: EditText

    private val refresh = object : Runnable {
        override fun run() {
            statusView.text = if (MockService.running) "RUNNING\n${MockService.status}" else "Stopped\n${MockService.status}"
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        fun add(v: android.view.View) = col.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = pad / 2 })
        fun button(label: String, onClick: () -> Unit) = Button(this).apply { text = label; setOnClickListener { onClick() } }

        info = TextView(this).apply { textSize = 16f }
        add(info)
        add(button("Load CSV (name, lat, long)…") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), pickCsv)
        })
        add(TextView(this).apply { text = "Switch every:" })
        spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, intervals.map { it.first })
        }
        add(spinner)
        add(TextView(this).apply { text = "Start from point #:" })
        startAt = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText("1") }
        add(startAt)
        add(button("START") { start() })
        add(button("STOP") { startService(Intent(this, MockService::class.java).setAction(MockService.ACTION_STOP)) })
        statusView = TextView(this).apply { textSize = 18f }
        add(statusView)
        add(TextView(this).apply {
            text = "Setup once: enable Developer options, then Developer options → Select mock location app → Location Changer. " +
                "Turn alarm volume up: the switch beep plays on the alarm stream."
        })
        add(button("Open Developer options") { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) })
        setContentView(ScrollView(this).apply { addView(col) })
        showInfo()
    }

    override fun onResume() { super.onResume(); ui.post(refresh) }
    override fun onPause() { ui.removeCallbacks(refresh); super.onPause() }

    private fun showInfo() {
        val pts = MockService.loadPoints(this)
        val src = if (MockService.pointsFile(this).exists()) "loaded CSV" else "built-in points.csv"
        info.text = "${pts.size} points ($src)"
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != pickCsv || resultCode != RESULT_OK) return
        val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return
        if (parsePoints(text).isEmpty()) { Toast.makeText(this, "No valid rows (expected name,lat,long)", Toast.LENGTH_LONG).show(); return }
        MockService.pointsFile(this).writeText(text)
        showInfo()
    }

    private fun start() {
        val needed = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) needed += Manifest.permission.POST_NOTIFICATIONS
        val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) { requestPermissions(missing.toTypedArray(), 1); return }
        val i = Intent(this, MockService::class.java)
            .putExtra(MockService.EXTRA_INTERVAL_SEC, intervals[spinner.selectedItemPosition].second)
            .putExtra(MockService.EXTRA_START_INDEX, (startAt.text.toString().toIntOrNull() ?: 1) - 1)
        startForegroundService(i)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) start()
        else Toast.makeText(this, "Location permission is required", Toast.LENGTH_LONG).show()
    }
}
