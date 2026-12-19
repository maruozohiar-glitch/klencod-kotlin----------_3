package eletihadelarabi.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * الاتحاد العربي - البرنامج المحاسبي (نسخة أندرويد Kotlin)
 *
 * الميزات:
 *   - دليل حسابات + قيود يومية (يدوية وتلقائية)
 *   - فواتير: بيع / تأجير / شراء / إيجار معدات مستأجرة (مع ضريبة وتكلفة المبيعات)
 *   - سندات: قبض / صرف مورد / مصروف / إيداع شريك / سحب شريك
 *   - تقارير: كشف حساب، ميزان مراجعة، قائمة دخل، مركز مالي
 *   - حفظ تلقائي على الجهاز + نسخة احتياطية JSON (متوافقة مع نسخة الويب)
 *   - استعادة من ملف أو من الحافظة
 */

// ============================================================
// النماذج
// ============================================================
private class Acct(val c: String, val n: String, val t: String)
private class Line(val a: String, val d: Double, val c: Double)
private class Entry(
    val id: Int,
    val date: String,
    val desc: String,
    val lines: List<Line>,
    val ref: Int,
    val party: String
)
private class Item(val d: String, val q: Double, val p: Double)
private class Inv(
    val id: Int,
    val no: String,
    val t: String,
    val cust: String,
    val date: String,
    val v: Double,
    val net: Double,
    val vat: Double,
    val total: Double,
    val items: List<Item>
)

class MainActivity : Activity() {

    // ============================================================
    // الألوان
    // ============================================================
    private val colorBg = 0xFF0F1B33.toInt()
    private val colorSurface = 0xFF1B2A4A.toInt()
    private val colorSurfaceAlt = 0xFF24365C.toInt()
    private val colorGold = 0xFFD8AE3C.toInt()
    private val colorText = 0xFFF1F5F9.toInt()
    private val colorMuted = 0xFF9AA8C2.toInt()
    private val colorBorder = 0xFF334566.toInt()
    private val colorGood = 0xFF3FB950.toInt()
    private val colorBad = 0xFFF85149.toInt()
    private val colorNavy = 0xFF14213A.toInt()

    // ============================================================
    // الحالة
    // ============================================================
    private val accts = mutableListOf<Acct>()
    private val entries = mutableListOf<Entry>()
    private val invs = mutableListOf<Inv>()
    private var seq = 1
    private var iseq = 1
    private var coName = "الاتحاد العربي"
    private var coSub = "لخدمة المشروعات"
    private var coAddr = ""
    private var coPhone = ""
    private var coTax = ""

    private lateinit var prefs: SharedPreferences
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var titleTv: TextView
    private val tabButtons = mutableListOf<Button>()
    private var curTab = 0
    private val tabNames = arrayOf("الرئيسية", "فواتير", "سندات", "قيود", "تقارير", "المزيد")

    private val invTypes = listOf("sale", "rent", "buy", "rin")
    private val invNames = listOf(
        "فاتورة بيع معدات",
        "فاتورة تأجير معدات",
        "فاتورة شراء معدات",
        "فاتورة إيجار معدات مستأجرة"
    )

    // ============================================================
    // أدوات مساعدة
    // ============================================================
    private fun dp(value: Int): Int =
        Math.round(value * resources.displayMetrics.density)

    private fun f(v: Double): String = String.format(Locale.US, "%,.2f", v)

    private fun r2(v: Double): Double = Math.round(v * 100.0) / 100.0

    private fun today(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun okDate(s: String): Boolean = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(s)

    private fun msg(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    }

    private fun normDigits(s: String): String {
        val sb = StringBuilder()
        for (ch in s) {
            if (ch >= '\u0660' && ch <= '\u0669') {
                sb.append('0' + (ch - '\u0660'))
            } else if (ch >= '\u06F0' && ch <= '\u06F9') {
                sb.append('0' + (ch - '\u06F0'))
            } else if (ch == '\u066B') {
                sb.append('.')
            } else if (ch == '\u066C' || ch == ',') {
                // فاصل آلاف: يُتجاهل
            } else {
                sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    private fun num(e: EditText): Double =
        normDigits(e.text.toString()).toDoubleOrNull() ?: 0.0

    private fun txt(e: EditText): String = e.text.toString().trim()

    private fun acctName(code: String): String {
        for (a in accts) if (a.c == code) return a.n
        return code
    }

    private fun bal(code: String): Double {
        var d = 0.0
        var c = 0.0
        for (e in entries) for (l in e.lines) if (l.a == code) {
            d += l.d
            c += l.c
        }
        return d - c
    }

    private fun natBal(a: Acct): Double =
        if (a.t == "A" || a.t == "X") bal(a.c) else -bal(a.c)

    private fun sumType(t: String): Double {
        var s = 0.0
        for (a in accts) if (a.t == t) s += natBal(a)
        return s
    }

    private fun addEntry(date: String, desc: String, ls: List<Line>, ref: Int, party: String) {
        val clean = ls.filter { it.d != 0.0 || it.c != 0.0 }
        entries.add(Entry(seq++, date, desc, clean, ref, party))
    }

    // ============================================================
    // أدوات الواجهة
    // ============================================================
    private fun lp(w: Int = -1, h: Int = -2, top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top) }

    private fun tv(t: String, size: Float = 14f, color: Int = colorText, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = t
            setTextColor(color)
            setTextSize(size)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun field(hint: String, numeric: Boolean = false, initial: String = ""): EditText =
        EditText(this).apply {
            this.hint = hint
            setText(initial)
            setTextColor(colorText)
            setHintTextColor(colorMuted)
            setTextSize(14f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            inputType = if (numeric)
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            else
                InputType.TYPE_CLASS_TEXT
            background = GradientDrawable().apply {
                setColor(colorBg)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), colorBorder)
            }
        }

    private fun card(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                setColor(colorSurface)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), colorBorder)
            }
        }

    private fun addCard(c: LinearLayout) {
        content.addView(c, lp(top = 10))
    }

    private fun btn(label: String, primary: Boolean = false, danger: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setTextSize(13f)
            isAllCaps = false
            setTextColor(if (primary) colorNavy else if (danger) colorBad else colorText)
            background = GradientDrawable().apply {
                setColor(if (primary) colorGold else colorSurfaceAlt)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), if (primary) colorGold else if (danger) colorBad else colorBorder)
            }
            setOnClickListener { onClick() }
        }

    private fun picker(options: List<String>, start: Int = 0, onChange: (Int) -> Unit = {}): Button {
        val b = Button(this)
        b.isAllCaps = false
        b.setTextSize(13f)
        b.setTextColor(colorText)
        b.background = GradientDrawable().apply {
            setColor(colorSurfaceAlt)
            cornerRadius = dp(8).toFloat()
            setStroke(dp(1), colorBorder)
        }
        b.tag = start
        b.text = options[start] + "  ▾"
        b.setOnClickListener {
            AlertDialog.Builder(this)
                .setItems(options.toTypedArray()) { _, i ->
                    b.tag = i
                    b.text = options[i] + "  ▾"
                    onChange(i)
                }
                .show()
        }
        return b
    }

    private fun pickIdx(b: Button): Int = (b.tag as Int)

    private fun watch(action: () -> Unit): TextWatcher =
        object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                action()
            }
        }

    private fun confirm(title: String, message: String, onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("تأكيد") { _, _ -> onYes() }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun trow(cols: List<String>, weights: List<Float>, bold: Boolean = false, color: Int = colorText, size: Float = 12f): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        for (i in cols.indices) {
            r.addView(tv(cols[i], size, color, bold), LinearLayout.LayoutParams(0, -2, weights[i]))
        }
        return r
    }

    private fun divider(): View =
        View(this).apply { setBackgroundColor(colorBorder) }

    // ============================================================
    // onCreate
    // ============================================================
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = colorBg
        window.navigationBarColor = colorBg

        prefs = getSharedPreferences("ittihad", MODE_PRIVATE)
        accts.addAll(defaultAccts())
        loadAll()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorBg)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        // الترويسة
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setBackgroundColor(colorSurface)
        }
        titleTv = tv(coName, 18f, colorGold, true)
        header.addView(titleTv)
        header.addView(tv("نظام المحاسبة", 11f, colorMuted))
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        // المحتوى
        scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(2), dp(12), dp(16))
        }
        scroll.addView(content, LinearLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // شريط التبويبات
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setBackgroundColor(colorSurface)
        }
        for (i in tabNames.indices) {
            val b = Button(this).apply {
                text = tabNames[i]
                setTextSize(11f)
                isAllCaps = false
                setPadding(0, 0, 0, 0)
                setOnClickListener { show(i) }
            }
            bar.addView(b, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
            tabButtons.add(b)
        }
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))

        setContentView(root)
        show(0)
    }

    private fun show(tab: Int) {
        curTab = tab
        content.removeAllViews()
        for (i in tabButtons.indices) {
            val sel = i == tab
            tabButtons[i].background = GradientDrawable().apply {
                setColor(if (sel) colorGold else colorSurfaceAlt)
                cornerRadius = dp(10).toFloat()
            }
            tabButtons[i].setTextColor(if (sel) colorNavy else colorText)
        }
        when (tab) {
            0 -> screenHome()
            1 -> screenInv()
            2 -> screenVoucher()
            3 -> screenJournal()
            4 -> screenReports()
            else -> screenMore()
        }
        scroll.post { scroll.scrollTo(0, 0) }
    }

    // ============================================================
    // الرئيسية
    // ============================================================
    private fun screenHome() {
        val cash = bal("1101") + bal("1102")
        val rev = sumType("R")
        val exp = sumType("X")
        val c = card()
        c.addView(tv("ملخص الحالة", 16f, colorGold, true))
        c.addView(trow(listOf("النقدية والبنك", f(cash)), listOf(1f, 1f), true), lp(top = 8))
        c.addView(trow(listOf("مستحق من العملاء", f(bal("1103"))), listOf(1f, 1f)))
        c.addView(trow(listOf("مستحق للموردين", f(-bal("2101"))), listOf(1f, 1f)))
        c.addView(divider(), lp(-1, 1, 6))
        c.addView(trow(listOf("إجمالي الإيرادات", f(rev)), listOf(1f, 1f)))
        c.addView(trow(listOf("إجمالي المصروفات", f(exp)), listOf(1f, 1f)))
        c.addView(
            trow(listOf("صافي الربح", f(rev - exp)), listOf(1f, 1f), true,
                if (rev - exp >= 0) colorGood else colorBad)
        )
        addCard(c)

        val c2 = card()
        c2.addView(tv("اختصارات", 14f, colorMuted))
        c2.addView(btn("+ فاتورة جديدة", true) { show(1) }, lp(-1, dp(46), 8))
        c2.addView(btn("+ سند قبض / صرف") { show(2) }, lp(-1, dp(46), 6))
        c2.addView(btn("+ قيد يدوي") { show(3) }, lp(-1, dp(46), 6))
        addCard(c2)

        val c3 = card()
        c3.addView(tv("عدد الفواتير: ${invs.size}   |   عدد القيود: ${entries.size}", 12f, colorMuted))
        c3.addView(tv("تنبيه: البيانات محفوظة على هذا الجهاز. خذ نسخة احتياطية من تبويب \"المزيد\" بانتظام.", 12f, colorMuted), lp(top = 6))
        addCard(c3)
    }

    // ============================================================
    // الفواتير
    // ============================================================
    private fun screenInv() {
        val c = card()
        c.addView(tv("فاتورة جديدة", 16f, colorGold, true))
        val tp = picker(invNames)
        c.addView(tp, lp(-1, dp(46), 8))
        val cust = field("اسم العميل / المورد")
        c.addView(cust, lp(top = 6))
        val date = field("التاريخ (yyyy-MM-dd)", false, today())
        c.addView(date, lp(top = 6))
        val cost = field("تكلفة المعدات المباعة (للبيع فقط)", true)
        c.addView(cost, lp(top = 6))
        val vat = field("نسبة الضريبة %", true, "14")
        c.addView(vat, lp(top = 6))

        val itemsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(itemsBox, lp(top = 6))
        val rowD = mutableListOf<EditText>()
        val rowQ = mutableListOf<EditText>()
        val rowP = mutableListOf<EditText>()
        val totalTv = tv("", 13f, colorGold, true)

        fun recalc() {
            var n = 0.0
            for (i in rowQ.indices) n += num(rowQ[i]) * num(rowP[i])
            val v = n * num(vat) / 100.0
            totalTv.text = "الصافي ${f(n)}  |  الضريبة ${f(v)}  |  الإجمالي ${f(n + v)}"
        }

        fun addRow() {
            val d = field("وصف المعدة / الخدمة")
            val q = field("الكمية", true, "1")
            val p = field("السعر", true)
            q.addTextChangedListener(watch { recalc() })
            p.addTextChangedListener(watch { recalc() })
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            box.addView(d, lp(top = 8))
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            r.addView(q, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(4) })
            r.addView(p, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(4) })
            box.addView(r, lp(top = 4))
            itemsBox.addView(box)
            rowD.add(d)
            rowQ.add(q)
            rowP.add(p)
        }
        vat.addTextChangedListener(watch { recalc() })
        addRow()
        recalc()

        c.addView(btn("+ إضافة بند") { addRow() }, lp(-1, dp(42), 8))
        c.addView(totalTv, lp(top = 8))
        c.addView(btn("حفظ وترحيل للقيود", true) {
            val t = invTypes[pickIdx(tp)]
            val name = invNames[pickIdx(tp)]
            val custName = txt(cust)
            val ds = txt(date)
            val items = mutableListOf<Item>()
            for (i in rowD.indices) {
                val desc = txt(rowD[i])
                val p = num(rowP[i])
                val q = if (num(rowQ[i]) > 0) num(rowQ[i]) else 1.0
                if (desc.isNotEmpty() && p > 0) items.add(Item(desc, q, p))
            }
            if (items.isEmpty() || custName.isEmpty() || !okDate(ds)) {
                msg("أدخل الاسم والتاريخ (yyyy-MM-dd) وبنداً واحداً على الأقل بوصف وسعر")
            } else {
                var net = 0.0
                for (im in items) net += im.q * im.p
                val v = num(vat)
                val vatAmt = r2(net * v / 100.0)
                net = r2(net)
                val total = r2(net + vatAmt)
                val id = iseq++
                val no = "INV-" + String.format(Locale.US, "%04d", id)
                val ls = mutableListOf<Line>()
                when (t) {
                    "sale" -> { ls.add(Line("1103", total, 0.0)); ls.add(Line("4101", 0.0, net)); ls.add(Line("2102", 0.0, vatAmt)) }
                    "rent" -> { ls.add(Line("1103", total, 0.0)); ls.add(Line("4102", 0.0, net)); ls.add(Line("2102", 0.0, vatAmt)) }
                    "buy" -> { ls.add(Line("1202", net, 0.0)); ls.add(Line("1301", vatAmt, 0.0)); ls.add(Line("2101", 0.0, total)) }
                    else -> { ls.add(Line("5102", net, 0.0)); ls.add(Line("1301", vatAmt, 0.0)); ls.add(Line("2101", 0.0, total)) }
                }
                val cst = if (t == "sale") num(cost) else 0.0
                if (cst > 0) {
                    ls.add(Line("5101", cst, 0.0))
                    ls.add(Line("1202", 0.0, cst))
                }
                invs.add(Inv(id, no, t, custName, ds, v, net, vatAmt, total, items))
                addEntry(ds, name + " " + no + " - " + custName, ls, id, custName)
                saveAll()
                showInvoice(invs[invs.size - 1])
            }
        }, lp(-1, dp(48), 10))
        addCard(c)

        if (invs.isEmpty()) {
            val e = card()
            e.addView(tv("لا توجد فواتير بعد.", 13f, colorMuted))
            addCard(e)
        }
        for (i in invs.