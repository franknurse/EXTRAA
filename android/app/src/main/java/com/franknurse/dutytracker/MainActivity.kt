package com.franknurse.dutytracker

import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        val TYPES = listOf("extra", "night", "call")
        val TYPE_LABELS = mapOf("extra" to "Extra Duty", "night" to "Night Duty", "call" to "On-Call")
        val TYPE_COLORS = mapOf("extra" to 0xFFF59E0B.toInt(), "night" to 0xFF7C3AED.toInt(), "call" to 0xFF10B981.toInt())
        val DAY_NAMES = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    }

    private lateinit var prefs: android.content.SharedPreferences
    private val cal: Calendar = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1) }
    private var monthData = defaultData()
    private var selectedType = "extra"
    private val undoStack = mutableListOf<UndoEntry>()
    private var showingSummary = false
    private val fmt = NumberFormat.getNumberInstance(Locale.US)

    private class UndoEntry(val key: String?, val data: String?, val all: Map<String, String>?)

    // ---------- Data helpers ----------

    private fun key(c: Calendar = cal) = "duty-${c.get(Calendar.YEAR)}-${c.get(Calendar.MONTH) + 1}"

    private fun defaultData() = JSONObject()
        .put("extra", JSONArray())
        .put("night", JSONArray())
        .put("call", JSONArray())
        .put("rates", JSONObject().put("extra", 15000).put("night", 10000).put("call", 5000))
        .put("paid", false)
        .put("notes", JSONObject())

    private fun loadData(key: String): JSONObject {
        val raw = prefs.getString(key, null) ?: return defaultData()
        return try {
            val parsed = JSONObject(raw)
            val base = defaultData()
            for (t in TYPES) if (!parsed.has(t)) parsed.put(t, base.getJSONArray(t))
            if (!parsed.has("rates")) parsed.put("rates", base.getJSONObject("rates"))
            if (!parsed.has("notes")) parsed.put("notes", JSONObject())
            if (!parsed.has("paid")) parsed.put("paid", false)
            parsed
        } catch (e: Exception) { defaultData() }
    }

    private fun saveData(key: String, data: JSONObject) {
        prefs.edit().putString(key, data.toString()).apply()
    }

    private fun allDutyKeys(): List<String> =
        prefs.all.keys.filter { it.startsWith("duty-") }.sorted()

    private fun snapshotMonth(): UndoEntry =
        UndoEntry(key(), monthData.toString(), null)

    private fun snapshotAll(): UndoEntry {
        val map = mutableMapOf<String, String>()
        for (k in allDutyKeys()) prefs.getString(k, null)?.let { map[k] = it }
        return UndoEntry(null, null, map)
    }

    private fun pushUndo(e: UndoEntry) {
        undoStack.add(e)
        if (undoStack.size > 20) undoStack.removeAt(0)
        findViewById<View>(R.id.btnUndo).isEnabled = true
    }

    private fun arr(data: JSONObject, t: String): JSONArray = data.getJSONArray(t)

    private fun dayHas(data: JSONObject, day: Int, t: String): Boolean {
        for (i in 0 until arr(data, t).length()) if (arr(data, t).getInt(i) == day) return true
        return false
    }

    private fun dayTypes(data: JSONObject, day: Int): List<String> =
        TYPES.filter { dayHas(data, day, it) }

    private fun setDay(data: JSONObject, day: Int, t: String, on: Boolean) {
        val a = JSONArray()
        for (i in 0 until arr(data, t).length()) {
            val d = arr(data, t).getInt(i)
            if (d != day) a.put(d)
        }
        if (on) a.put(day)
        val sorted = JSONArray()
        a.toList().sorted().forEach { sorted.put(it) }
        data.put(t, sorted)
    }

    // ---------- Lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences("duty_tracker", MODE_PRIVATE)

        // Theme: 0 = follow system, 1 = light, 2 = dark
        when (prefs.getInt("theme-mode", 0)) {
            1 -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
            2 -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
            else -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        }
        findViewById<ImageButton>(R.id.btnTheme).setOnClickListener {
            val next = (prefs.getInt("theme-mode", 0) + 1) % 3
            prefs.edit().putInt("theme-mode", next).apply()
            when (next) {
                1 -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                2 -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                else -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
            }
            toast(if (next == 2) "Dark mode" else if (next == 1) "Light mode" else "Follow system")
        }

        findViewById<ImageButton>(R.id.btnPrevMonth).setOnClickListener {
            cal.add(Calendar.MONTH, -1); loadMonth(); vibrate()
        }
        findViewById<ImageButton>(R.id.btnNextMonth).setOnClickListener {
            cal.add(Calendar.MONTH, 1); loadMonth(); vibrate()
        }
        findViewById<ImageButton>(R.id.btnUndo).setOnClickListener { undo() }
        findViewById<ImageButton>(R.id.btnViewSwitch).setOnClickListener {
            showingSummary = !showingSummary
            findViewById<View>(R.id.trackerView).visibility = if (showingSummary) View.GONE else View.VISIBLE
            findViewById<View>(R.id.summaryView).visibility = if (showingSummary) View.VISIBLE else View.GONE
            if (showingSummary) renderSummary()
            vibrate()
        }

        setupChips()
        setupRates()
        setupBackupButtons()

        loadMonth()
        findViewById<ImageButton>(R.id.btnUndo).isEnabled = false
    }

    private fun vibrate() {
        @Suppress("DEPRECATION")
        val v = getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator
        v?.vibrate(8)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun loadMonth() {
        monthData = loadData(key())
        val r = monthData.getJSONObject("rates")
        findViewById<EditText>(R.id.rateExtra).setText(r.getInt("extra").toString())
        findViewById<EditText>(R.id.rateNight).setText(r.getInt("night").toString())
        findViewById<EditText>(R.id.rateCall).setText(r.getInt("call").toString())
        saveMonthData()
        renderTracker()
    }

    private fun saveMonthData() {
        val r = JSONObject()
            .put("extra", findViewById<EditText>(R.id.rateExtra).text.toString().toIntOrNull() ?: 0)
            .put("night", findViewById<EditText>(R.id.rateNight).text.toString().toIntOrNull() ?: 0)
            .put("call", findViewById<EditText>(R.id.rateCall).text.toString().toIntOrNull() ?: 0)
        monthData.put("rates", r)
        saveData(key(), monthData)
    }

    // ---------- Duty chips ----------

    private fun setupChips() {
        val chips = mapOf(
            R.id.chipExtra to "extra",
            R.id.chipNight to "night",
            R.id.chipCall to "call"
        )
        chips.forEach { (id, type) ->
            findViewById<TextView>(id).setOnClickListener {
                selectedType = type
                updateChipStyles()
                vibrate()
            }
        }
        updateChipStyles()
    }

    private fun updateChipStyles() {
        val map = mapOf("extra" to R.id.chipExtra, "night" to R.id.chipNight, "call" to R.id.chipCall)
        map.forEach { (type, id) ->
            val tv = findViewById<TextView>(id)
            if (type == selectedType) {
                tv.background = getDrawable(
                    when (type) {
                        "extra" -> R.drawable.bg_chip_extra
                        "night" -> R.drawable.bg_day_night
                        else -> R.drawable.bg_day_call
                    }
                )
            } else {
                tv.background = getDrawable(R.drawable.bg_button)
            }
            tv.setTextColor(if (type == selectedType) TYPE_COLORS[type]!! else getColor(R.color.text_secondary))
        }
    }

    // ---------- Rates ----------

    private fun setupRates() {
        for (id in listOf(R.id.rateExtra, R.id.rateNight, R.id.rateCall)) {
            findViewById<EditText>(id).setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) { saveMonthData(); renderTracker() }
            }
        }
    }

    // ---------- Calendar ----------

    private fun renderTracker() {
        val label = SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(cal.time)
        val paidBadge = if (monthData.optBoolean("paid")) "  PAID" else "  PENDING"
        findViewById<TextView>(R.id.monthLabel).text = label + paidBadge

        val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val firstDow = cal.apply { set(Calendar.DAY_OF_MONTH, 1) }.get(Calendar.DAY_OF_WEEK)
        val offset = (firstDow + 5) % 7 // Monday-first

        val grid = findViewById<RecyclerView>(R.id.calendarGrid)
        grid.layoutManager = GridLayoutManager(this, 7)
        grid.adapter = CalendarAdapter(daysInMonth, offset)

        // Stats
        val r = monthData.getJSONObject("rates")
        var grand = 0L
        var totalDuties = 0
        val weekdayCounts = mutableMapOf<Int, Int>()
        TYPES.forEach { t ->
            val count = arr(monthData, t).length()
            grand += count.toLong() * r.getInt(t).toLong()
            totalDuties += count
            for (i in 0 until arr(monthData, t).length()) {
                val day = arr(monthData, t).getInt(i)
                val c = cal.clone() as Calendar
                c.set(Calendar.DAY_OF_MONTH, day)
                weekdayCounts[c.get(Calendar.DAY_OF_WEEK)] =
                    (weekdayCounts[c.get(Calendar.DAY_OF_WEEK)] ?: 0) + 1
            }
            findViewById<TextView>(
                when (t) { "extra" -> R.id.countExtra; "night" -> R.id.countNight; else -> R.id.countCall }
            ).text = count.toString()
        }
        findViewById<TextView>(R.id.grandTotal).text = "TZS " + fmt.format(grand)
        findViewById<TextView>(R.id.statDuties).text = totalDuties.toString()

        var busiest = "-"
        var best = 0
        weekdayCounts.forEach { (wd, n) -> if (n > best) { best = n; busiest = DAY_NAMES[wd - 1] } }
        findViewById<TextView>(R.id.statBusiest).text = busiest
        findViewById<TextView>(R.id.statAvg).text =
            if (totalDuties > 0) "TZS " + fmt.format(grand / totalDuties) else "0"
    }

    private inner class CalendarAdapter(private val daysInMonth: Int, private val offset: Int) :
        RecyclerView.Adapter<CalendarAdapter.DayHolder>() {

        private inner class DayHolder(val root: TextView) : RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DayHolder {
            val tv = TextView(this@MainActivity)
            val lp = GridLayoutManager.LayoutParams(
                GridLayoutManager.LayoutParams.MATCH_PARENT, 52.dpToPx()
            )
            lp.setMargins(2.dpToPx(), 2.dpToPx(), 2.dpToPx(), 2.dpToPx())
            tv.layoutParams = lp
            tv.gravity = Gravity.CENTER
            tv.textSize = 15f
            tv.isClickable = true
            tv.isFocusable = true
            return DayHolder(tv)
        }

        override fun getItemCount() = offset + daysInMonth

        override fun onBindViewHolder(holder: DayHolder, pos: Int) {
            val tv = holder.root
            if (pos < offset) {
                tv.text = ""
                tv.background = null
                tv.isClickable = false
                return
            }
            val day = pos - offset + 1
            val types = dayTypes(monthData, day)
            tv.isClickable = true

            tv.background = getDrawable(
                when {
                    types.size == 1 -> when (types[0]) {
                        "extra" -> R.drawable.bg_day_extra
                        "night" -> R.drawable.bg_day_night
                        else -> R.drawable.bg_day_call
                    }
                    isToday(day) -> R.drawable.bg_day_today
                    else -> R.drawable.bg_button
                }
            )

            val note = monthData.optJSONObject("notes")?.optString(day.toString(), "") ?: ""
            tv.text = if (note.isNotEmpty()) "$day \u270E" else day.toString()
            tv.setTextColor(
                when {
                    types.size == 1 -> TYPE_COLORS[types[0]]!!
                    else -> getColor(R.color.text)
                }
            )

            tv.setOnClickListener {
                pushUndo(snapshotMonth())
                val had = dayHas(monthData, day, selectedType)
                setDay(monthData, day, selectedType, !had)
                saveMonthData()
                renderTracker()
                vibrate()
                toast(TYPE_LABELS[selectedType] + if (had) " removed" else " added")
            }
            tv.setOnLongClickListener {
                openDayEditor(day)
                true
            }
        }

        private fun isToday(day: Int): Boolean {
            val now = Calendar.getInstance()
            return now.get(Calendar.YEAR) == cal.get(Calendar.YEAR) &&
                now.get(Calendar.MONTH) == cal.get(Calendar.MONTH) &&
                now.get(Calendar.DAY_OF_MONTH) == day
        }
    }

    private fun Int.dpToPx(): Int = (this * resources.displayMetrics.density).toInt()

    // ---------- Day editor ----------

    private fun openDayEditor(day: Int) {
        val container = LinearLayout(this)
        container.orientation = LinearLayout.VERTICAL
        container.setPadding(48, 32, 48, 16)

        val checks = mutableMapOf<String, CheckBox>()
        for (t in TYPES) {
            val cb = CheckBox(this)
            cb.text = TYPE_LABELS[t]
            cb.isChecked = dayHas(monthData, day, t)
            cb.setTextColor(TYPE_COLORS[t]!!)
            checks[t] = cb
            container.addView(cb)
        }

        container.addView(TextView(this).apply {
            text = getString(R.string.note_hint)
            setPadding(0, 24, 0, 8)
        })
        val noteInput = EditText(this)
        noteInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        noteInput.setText(monthData.optJSONObject("notes")?.optString(day.toString(), "") ?: "")
        container.addView(noteInput)

        AlertDialog.Builder(this)
            .setTitle("Day $day - " + SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(cal.time))
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                pushUndo(snapshotMonth())
                checks.forEach { (t, cb) -> setDay(monthData, day, t, cb.isChecked) }
                val notes = monthData.optJSONObject("notes") ?: JSONObject().also { monthData.put("notes", it) }
                val note = noteInput.text.toString().trim()
                if (note.isNotEmpty()) notes.put(day.toString(), note) else notes.remove(day.toString())
                saveMonthData()
                renderTracker()
                toast("Day saved")
            }
            .setNeutralButton(R.string.clear_day) { _, _ ->
                pushUndo(snapshotMonth())
                TYPES.forEach { setDay(monthData, day, it, false) }
                monthData.optJSONObject("notes")?.remove(day.toString())
                saveMonthData()
                renderTracker()
                toast("Day cleared")
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
        vibrate()
    }

    // ---------- Undo ----------

    private fun undo() {
        val entry = undoStack.removeLastOrNull() ?: return
        if (entry.all != null) {
            for (k in allDutyKeys()) prefs.edit().remove(k).apply()
            entry.all.forEach { (k, v) -> prefs.edit().putString(k, v).apply() }
            loadMonth()
        } else if (entry.key != null && entry.data != null) {
            saveData(entry.key, JSONObject(entry.data))
            if (entry.key == key()) monthData = loadData(key())
            loadMonth()
        }
        if (showingSummary) renderSummary() else renderTracker()
        if (undoStack.isEmpty()) findViewById<ImageButton>(R.id.btnUndo).isEnabled = false
        toast("Undone")
    }

    // ---------- Summary ----------

    private fun renderSummary() {
        val container = findViewById<LinearLayout>(R.id.summaryContainer)
        container.removeAllViews()

        val keys = (allDutyKeys() + key()).distinct().sorted().reversed()

        // --- Monthly summary with selector ---
        container.addView(sectionTitle("MONTHLY SUMMARY"))
        val spinner = Spinner(this)
        val labels = keys.map { k ->
            val p = k.removePrefix("duty-").split("-")
            SimpleDateFormat("MMMM yyyy", Locale.ENGLISH)
                .format(Calendar.getInstance().apply { set(p[0].toInt(), p[1].toInt() - 1, 1) }.time)
        }
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        container.addView(spinner)
        val monthlyBox = LinearLayout(this)
        monthlyBox.orientation = LinearLayout.VERTICAL
        container.addView(monthlyBox)

        fun renderMonthly(k: String) {
            monthlyBox.removeAllViews()
            val data = loadData(k)
            val r = data.getJSONObject("rates")
            var total = 0L
            for (t in TYPES) {
                val days = arr(data, t).length()
                val sum = days.toLong() * r.getInt(t).toLong()
                total += sum
                monthlyBox.addView(tableRow(
                    TYPE_LABELS[t]!!,
                    fmt.format(r.getInt(t)),
                    days.toString(),
                    fmt.format(sum),
                    TYPE_COLORS[t]!!
                ))
            }
            monthlyBox.addView(totalCard(labelFor(k), total))

            val notes = data.optJSONObject("notes")
            if (notes != null && notes.length() > 0) {
                monthlyBox.addView(sectionTitle("NOTES"))
                val dayKeys = notes.keys().asSequence().mapNotNull { it.toIntOrNull() }.sorted()
                for (d in dayKeys) {
                    monthlyBox.addView(infoRow("Day $d", notes.getString(d.toString())))
                }
            }
        }
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = renderMonthly(keys[pos])
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        if (keys.isNotEmpty()) renderMonthly(keys[0])

        // --- All months table ---
        container.addView(sectionTitle("ALL MONTHS"))
        var grand = 0L
        for (k in keys.sorted()) {
            val data = loadData(k)
            val r = data.getJSONObject("rates")
            for (t in TYPES) {
                val days = arr(data, t).length()
                if (days == 0) continue
                val sum = days.toLong() * r.getInt(t).toLong()
                grand += sum
                container.addView(tableRow(
                    labelFor(k) + " - " + TYPE_LABELS[t]!!.substringBefore(" "),
                    fmt.format(r.getInt(t)),
                    days.toString(),
                    fmt.format(sum),
                    TYPE_COLORS[t]!!
                ))
            }
        }
        container.addView(totalCard("GRAND TOTAL", grand))

        // --- Yearly summary ---
        container.addView(sectionTitle("YEARLY SUMMARY"))
        val byYear = mutableMapOf<String, MutableMap<String, Long>>()
        for (k in keys.sorted()) {
            val data = loadData(k)
            val r = data.getJSONObject("rates")
            val y = k.removePrefix("duty-").split("-")[0]
            val m = byYear.getOrPut(y) { mutableMapOf("extra" to 0L, "night" to 0L, "call" to 0L, "total" to 0L) }
            for (t in TYPES) {
                val sum = arr(data, t).length().toLong() * r.getInt(t).toLong()
                m[t] = m[t]!! + sum
                m["total"] = m["total"]!! + sum
            }
        }
        byYear.keys.sorted().forEach { y ->
            val m = byYear[y]!!
            container.addView(tableRow(
                y,
                fmt.format(m["extra"]),
                fmt.format(m["night"]),
                fmt.format(m["total"]),
                getColor(R.color.accent)
            ))
        }

        // --- Payment status ---
        container.addView(sectionTitle("PAYMENT STATUS (tap to toggle)"))
        for (k in keys) {
            val data = loadData(k)
            val r = data.getJSONObject("rates")
            var total = 0L
            for (t in TYPES) total += arr(data, t).length().toLong() * r.getInt(t).toLong()
            if (total == 0L) continue
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = getDrawable(R.drawable.bg_button)
            row.setPadding(24, 20, 24, 20)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 0, 0, 12)
            row.layoutParams = lp

            val tv = TextView(this)
            tv.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            tv.text = labelFor(k) + "\nTZS " + fmt.format(total)
            tv.textSize = 14f
            row.addView(tv)

            val btn = Button(this)
            btn.text = if (data.optBoolean("paid")) "PAID" else "PENDING"
            btn.textSize = 12f
            btn.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (data.optBoolean("paid")) getColor(R.color.call) else getColor(R.color.extra)
            )
            btn.setTextColor(Color.WHITE)
            btn.setOnClickListener {
                data.put("paid", !data.optBoolean("paid"))
                saveData(k, data)
                renderSummary()
                if (k == key()) loadMonth()
                vibrate()
                toast(if (data.optBoolean("paid")) "Marked as paid" else "Marked as pending")
            }
            row.addView(btn)
            container.addView(row)
        }
    }

    private fun labelFor(k: String): String {
        val p = k.removePrefix("duty-").split("-")
        return SimpleDateFormat("MMMM yyyy", Locale.ENGLISH)
            .format(Calendar.getInstance().apply { set(p[0].toInt(), p[1].toInt() - 1, 1) }.time)
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextAppearance(R.style.SectionTitle)
    }

    private fun tableRow(c1: String, c2: String, c3: String, c4: String, color: Int): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.background = getDrawable(R.drawable.bg_button)
        row.setPadding(16, 12, 16, 12)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(0, 0, 0, 8)
        row.layoutParams = lp
        listOf(c1, c2, c3, c4).forEachIndexed { i, s ->
            val tv = TextView(this)
            tv.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, if (i == 0) 2f else 1f)
            tv.text = s
            tv.textSize = 12f
            tv.setTextColor(if (i == 0) color else getColor(R.color.text))
            tv.gravity = if (i == 0) Gravity.START else Gravity.END
            row.addView(tv)
        }
        return row
    }

    private fun infoRow(title: String, body: String): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.VERTICAL
        row.background = getDrawable(R.drawable.bg_button)
        row.setPadding(24, 16, 24, 16)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(0, 0, 0, 8)
        row.layoutParams = lp
        val t = TextView(this)
        t.text = title
        t.textSize = 13f
        t.setTypeface(null, android.graphics.Typeface.BOLD)
        row.addView(t)
        val b = TextView(this)
        b.text = body
        b.textSize = 12f
        b.setTextColor(getColor(R.color.text_secondary))
        row.addView(b)
        return row
    }

    private fun totalCard(label: String, total: Long): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.background = getDrawable(R.drawable.bg_total)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(32, 28, 32, 28)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(0, 4, 0, 12)
        row.layoutParams = lp
        val t = TextView(this)
        t.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        t.text = label
        t.setTextColor(Color.WHITE)
        t.textSize = 14f
        row.addView(t)
        val v = TextView(this)
        v.text = "TZS " + fmt.format(total)
        v.setTextColor(Color.WHITE)
        v.textSize = 18f
        v.setTypeface(null, android.graphics.Typeface.BOLD)
        row.addView(v)
        return row
    }

    // ---------- Backup / restore / share / clear ----------

    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) exportTo(uri)
    }
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFrom(uri)
    }

    private fun buildBackup(): JSONObject {
        val backup = JSONObject()
            .put("app", "duty-tracker")
            .put("version", 2)
            .put("months", JSONObject())
        for (k in allDutyKeys()) {
            prefs.getString(k, null)?.let { backup.getJSONObject("months").put(k, JSONObject(it)) }
        }
        return backup
    }

    private fun exportTo(uri: Uri) {
        contentResolver.openOutputStream(uri)?.use { out ->
            out.write(buildBackup().toString(2).toByteArray())
        }
        toast("Backup exported")
    }

    private fun importFrom(uri: Uri) {
        val text = contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
        try {
            val backup = JSONObject(text ?: throw Exception())
            val months = backup.getJSONObject("months")
            pushUndo(snapshotAll())
            for (k in months.keys()) {
                if (k.startsWith("duty-")) saveData(k, months.getJSONObject(k))
            }
            loadMonth()
            renderSummary()
            toast("Backup restored")
        } catch (e: Exception) {
            toast("Invalid backup file")
        }
    }

    private fun setupBackupButtons() {
        findViewById<Button>(R.id.btnExportBackup).setOnClickListener {
            exportFile.launch("duty-tracker-backup.json")
        }
        findViewById<Button>(R.id.btnImportBackup).setOnClickListener {
            importFile.launch(arrayOf("application/json", "text/*"))
        }
        findViewById<Button>(R.id.btnShareReport).setOnClickListener {
            val sb = StringBuilder("Duty Tracker Report\n\n")
            var grand = 0L
            for (k in allDutyKeys().sorted()) {
                val data = loadData(k)
                val r = data.getJSONObject("rates")
                for (t in TYPES) {
                    val days = arr(data, t).length()
                    if (days == 0) continue
                    val sum = days.toLong() * r.getInt(t).toLong()
                    grand += sum
                    sb.append(labelFor(k)).append(" | ").append(TYPE_LABELS[t])
                        .append(" | ").append(days).append(" days x ").append(fmt.format(r.getInt(t)))
                        .append(" = TZS ").append(fmt.format(sum)).append('\n')
                }
            }
            sb.append("\nGrand Total: TZS ").append(fmt.format(grand))
            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, sb.toString())
            }
            startActivity(android.content.Intent.createChooser(intent, "Share report"))
        }
        findViewById<Button>(R.id.btnClearAll).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Clear all data?")
                .setMessage("This will delete ALL your duty data. You can undo afterwards.")
                .setPositiveButton("Delete") { _, _ ->
                    pushUndo(snapshotAll())
                    for (k in allDutyKeys()) prefs.edit().remove(k).apply()
                    loadMonth()
                    renderSummary()
                    toast("All data cleared")
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }
}
