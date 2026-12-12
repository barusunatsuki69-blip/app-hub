package com.franco.apphub

import android.app.Activity
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.DragEvent
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.BreakIterator
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private class Entry(val pkg: String, val label: String, val ri: ResolveInfo)

    private class Section(
        val id: String,
        var name: String,
        var icon: String,
        var colorIdx: Int,
        val apps: MutableList<String>
    )

    private class Row(val icon: ImageView, val name: TextView, val sub: TextView, val check: CheckBox)

    private val sections = ArrayList<Section>()
    private var selectedId: String? = null
    private val missing = HashSet<String>()

    private lateinit var root: FrameLayout
    private lateinit var rail: LinearLayout
    private lateinit var railScroll: ScrollView
    private lateinit var scrim: View
    private lateinit var swipe: GestureDetector
    private lateinit var header: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private lateinit var trash: TextView

    private var grid: GridLayout? = null
    private var shownSection: Section? = null

    private var firstRender = true
    private var dragActive = false
    private var scrollDir = 0
    private var scrolling = false
    private var railOpen = false
    private var railForDrag = false

    // The app list and the icons are loaded off the main thread, so nothing can freeze the screen.
    private val ui = Handler(Looper.getMainLooper())
    private val bg = Executors.newFixedThreadPool(3)
    private var catalog: List<Entry>? = null
    private var catalogLoading = false
    private val catalogWaiters = ArrayList<() -> Unit>()
    private val iconCache = HashMap<String, Drawable.ConstantState>()

    private val pkgReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            loadCatalog(true, null)
        }
    }

    private val cDim = Color.parseColor("#8A8AA0")
    private val cCard = Color.parseColor("#1C1C28")
    private val cStroke = Color.parseColor("#2D2D40")
    private val cAccent = Color.parseColor("#8B5CF6")
    private val palette = intArrayOf(
        Color.parseColor("#8B5CF6"),
        Color.parseColor("#22D3EE"),
        Color.parseColor("#F472B6"),
        Color.parseColor("#34D399"),
        Color.parseColor("#FBBF24"),
        Color.parseColor("#FB7185"),
        Color.parseColor("#60A5FA"),
        Color.parseColor("#A3E635")
    )

    // Section icons (emoji written as escapes so this file stays plain ASCII).
    private val icons = arrayOf(
        // controller, joystick, alien, die, target, trophy, puzzle
        "\uD83C\uDFAE", "\uD83D\uDD79\uFE0F", "\uD83D\uDC7E", "\uD83C\uDFB2", "\uD83C\uDFAF", "\uD83C\uDFC6", "\uD83E\uDDE9",
        // test tube, wrench, tools, gear, laptop, phone, plug
        "\uD83E\uDDEA", "\uD83D\uDD27", "\uD83D\uDEE0\uFE0F", "\u2699\uFE0F", "\uD83D\uDCBB", "\uD83D\uDCF1", "\uD83D\uDD0C",
        // star, heart, fire, bolt, rocket, gem, gift
        "\u2B50", "\u2764\uFE0F", "\uD83D\uDD25", "\u26A1", "\uD83D\uDE80", "\uD83D\uDC8E", "\uD83C\uDF81",
        // speech, receiver, email, globe, lock, shield, robot
        "\uD83D\uDCAC", "\uD83D\uDCDE", "\uD83D\uDCE7", "\uD83C\uDF10", "\uD83D\uDD12", "\uD83D\uDEE1\uFE0F", "\uD83E\uDD16",
        // music, headphones, clapper, tv, camera, palette, books
        "\uD83C\uDFB5", "\uD83C\uDFA7", "\uD83C\uDFAC", "\uD83D\uDCFA", "\uD83D\uDCF7", "\uD83C\uDFA8", "\uD83D\uDCDA",
        // briefcase, money, cart, plane, map, house, folder
        "\uD83D\uDCBC", "\uD83D\uDCB0", "\uD83D\uDED2", "\u2708\uFE0F", "\uD83D\uDDFA\uFE0F", "\uD83C\uDFE0", "\uD83D\uDCC1"
    )

    // Keeps the page scrolling while an app tile is dragged near the top/bottom.
    private val autoScroll = object : Runnable {
        override fun run() {
            if (!dragActive || scrollDir == 0) {
                scrolling = false
                return
            }
            scroll.scrollBy(0, scrollDir * dp(8))
            scroll.postOnAnimation(this)
        }
    }

    // ---------- small helpers ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun withAlpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a shl 24)

    private fun rounded(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 1): GradientDrawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.RECTANGLE
        g.cornerRadius = dp(radiusDp).toFloat()
        g.setColor(color)
        if (strokeColor != 0) g.setStroke(dp(strokeDp), strokeColor)
        return g
    }

    private fun makeText(s: String, sp: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = sp
        t.setTextColor(color)
        if (bold) t.typeface = Typeface.DEFAULT_BOLD
        return t
    }

    private fun lpTop(topDp: Int): LinearLayout.LayoutParams {
        val l = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        l.topMargin = dp(topDp)
        return l
    }

    private fun button(label: String, bg: Int, fg: Int, stroke: Int, onClick: () -> Unit): TextView {
        val b = makeText(label, 16f, fg, true)
        b.gravity = Gravity.CENTER
        b.background = rounded(bg, 16, stroke)
        b.setPadding(dp(16), dp(14), dp(16), dp(14))
        b.setOnClickListener { onClick() }
        return b
    }

    // Three-bar button that brings the section rail back.
    private fun menuButton(): View {
        val b = LinearLayout(this)
        b.orientation = LinearLayout.VERTICAL
        b.gravity = Gravity.CENTER
        b.background = rounded(cCard, 14, cStroke)
        b.contentDescription = "Sections"
        for (k in 0 until 3) {
            val bar = View(this)
            bar.background = rounded(Color.WHITE, 1)
            val barLp = LinearLayout.LayoutParams(dp(18), dp(2))
            if (k > 0) barLp.topMargin = dp(4)
            b.addView(bar, barLp)
        }
        b.setOnClickListener { setRail(true) }
        return b
    }

    private fun greetingText(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            h < 5 -> "Late night"
            h < 12 -> "Good morning"
            h < 18 -> "Good afternoon"
            else -> "Good evening"
        }
    }

    private fun trashStyle(active: Boolean) {
        if (active) {
            trash.background = rounded(Color.parseColor("#5A1F2E"), 20, Color.parseColor("#FF6B81"))
        } else {
            trash.background = rounded(Color.parseColor("#2A1620"), 20, Color.parseColor("#7A2A3A"))
        }
    }

    // First visible character (an emoji can be several code points long).
    private fun firstGlyph(s: String): String {
        val t = s.trim()
        if (t.isEmpty()) return ""
        val bi = BreakIterator.getCharacterInstance()
        bi.setText(t)
        val end = bi.next()
        return if (end == BreakIterator.DONE) t else t.substring(0, end)
    }

    // Picks a fitting icon from the section name until the user chooses one by hand.
    private fun suggestIcon(name: String): String {
        val n = name.trim().lowercase()
        fun has(vararg keys: String): Boolean {
            for (k in keys) {
                if (n.contains(k)) return true
            }
            return false
        }
        return when {
            has("gpt", "assistant", "chatbot") || Regex("\\bai\\b").containsMatchIn(n) -> icons[27]
            has("homebrew", "hack") -> icons[7]
            has("game", "gaming", "console", "arcade") -> icons[0]
            has("emulat", "retro") -> icons[1]
            has("essential", "favorit", "favourit", "must") -> icons[14]
            has("tool", "util") -> icons[9]
            has("social", "chat", "messag", "friend") -> icons[21]
            has("music", "audio", "podcast", "radio") -> icons[28]
            has("video", "media", "stream", "movie", "film") -> icons[30]
            has("photo", "camera", "gallery", "picture") -> icons[32]
            has("work", "office", "business", "product") -> icons[35]
            has("study", "school", "learn", "book", "read") -> icons[34]
            has("shop", "store", "buy", "market") -> icons[37]
            has("bank", "money", "financ", "crypto", "wallet") -> icons[36]
            has("travel", "trip", "map", "navig") -> icons[38]
            has("health", "fitness", "sport", "gym") -> icons[15]
            has("web", "browser", "internet", "online") -> icons[24]
            has("secur", "privacy", "vpn") -> icons[25]
            has("system", "setting", "device") -> icons[10]
            else -> icons[41]
        }
    }

    // ---------- background work ----------

    private fun runBg(task: () -> Unit) {
        try {
            bg.execute { task() }
        } catch (e: Exception) {
        }
    }

    private fun loadCatalog(force: Boolean, then: (() -> Unit)?) {
        if (then != null) {
            if (catalog != null && !force) {
                then()
                return
            }
            catalogWaiters.add(then)
        }
        if (catalogLoading) return
        catalogLoading = true
        runBg {
            val pm = packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list: List<Entry> = try {
                pm.queryIntentActivities(launcher, 0)
                    .map { Entry(it.activityInfo.packageName, it.loadLabel(pm).toString(), it) }
                    .filter { it.pkg != packageName }
                    .distinctBy { it.pkg }
                    .sortedBy { it.label.lowercase() }
            } catch (e: Exception) {
                emptyList()
            }
            ui.post {
                catalog = list
                catalogLoading = false
                val ws = ArrayList(catalogWaiters)
                catalogWaiters.clear()
                for (w in ws) w()
            }
        }
    }

    // Shows an app icon without blocking: cached copy at once, otherwise loaded in the background.
    private fun bindIcon(iv: ImageView, pkg: String, loader: () -> Drawable?) {
        iv.tag = pkg
        val cs = iconCache[pkg]
        if (cs != null) {
            iv.setImageDrawable(cs.newDrawable(resources))
            return
        }
        iv.setImageDrawable(null)
        runBg {
            val d: Drawable? = try {
                loader()
            } catch (e: Exception) {
                null
            }
            if (d != null) {
                ui.post {
                    val st = d.constantState
                    if (st != null) iconCache[pkg] = st
                    if (iv.tag == pkg) iv.setImageDrawable(d)
                }
            }
        }
    }

    // ---------- storage ----------

    private fun load() {
        sections.clear()
        val prefs = getSharedPreferences("hub", MODE_PRIVATE)
        selectedId = prefs.getString("sel", null)
        val raw = prefs.getString("data", null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val apps = ArrayList<String>()
                val a = o.optJSONArray("apps")
                if (a != null) {
                    for (j in 0 until a.length()) apps.add(a.getString(j))
                }
                val name = o.optString("name", "Section")
                var icon = o.optString("icon", "")
                if (icon.isEmpty()) icon = suggestIcon(name)
                sections.add(Section(o.getString("id"), name, icon, o.optInt("color", 0), apps))
            }
        } catch (e: Exception) {
            sections.clear()
        }
    }

    private fun save() {
        val arr = JSONArray()
        for (s in sections) {
            val o = JSONObject()
            o.put("id", s.id)
            o.put("name", s.name)
            o.put("icon", s.icon)
            o.put("color", s.colorIdx)
            val a = JSONArray()
            for (p in s.apps) a.put(p)
            o.put("apps", a)
            arr.put(o)
        }
        getSharedPreferences("hub", MODE_PRIVATE).edit()
            .putString("data", arr.toString())
            .putString("sel", selectedId)
            .apply()
    }

    // After a drag: the tiles on screen are the truth for the section being shown. Apps that are
    // only hidden because they are currently uninstalled stay remembered at the end of the list.
    private fun persistFromViews() {
        val sec = shownSection ?: return
        val g = grid ?: return
        val shown = ArrayList<String>()
        for (i in 0 until g.childCount) {
            val p = g.getChildAt(i).tag as? String
            if (p != null && p !in shown) shown.add(p)
        }
        val keep = sec.apps.filter { it in missing && it !in shown }
        sec.apps.clear()
        sec.apps.addAll(shown)
        sec.apps.addAll(keep)
        save()
    }

    // ---------- screen ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0B0B12")
        window.navigationBarColor = Color.parseColor("#171126")
        load()

        root = FrameLayout(this)
        root.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#0B0B12"), Color.parseColor("#171126"))
        )

        val main = FrameLayout(this)
        root.addView(main, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Left rail: one icon per section. It slides in over the panel and out again.
        railScroll = ScrollView(this)
        railScroll.isVerticalScrollBarEnabled = false
        railScroll.setBackgroundColor(Color.parseColor("#0D0D14"))
        rail = LinearLayout(this)
        rail.orientation = LinearLayout.VERTICAL
        rail.setPadding(0, dp(16), 0, dp(24))
        railScroll.addView(rail)

        // Main panel: section title and the app grid, always full width.
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        main.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        header = LinearLayout(this)
        header.orientation = LinearLayout.VERTICAL
        header.setPadding(dp(16), dp(24), dp(8), dp(8))
        panel.addView(header)

        scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(16), dp(4), dp(16), dp(140))
        scroll.addView(content)
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Dim layer behind the rail while it is open; tap it to close the rail.
        scrim = View(this)
        scrim.setBackgroundColor(Color.parseColor("#99000000"))
        scrim.alpha = 0f
        scrim.setOnClickListener { setRail(false) }
        scrim.isClickable = false
        main.addView(scrim, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        main.addView(railScroll, FrameLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.MATCH_PARENT))

        trash = makeText("Drop here to remove", 14f, Color.parseColor("#FF9AAA"), true)
        trash.gravity = Gravity.CENTER
        trash.alpha = 0f
        trashStyle(false)
        val tlp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(64), Gravity.BOTTOM)
        tlp.setMargins(dp(72 + 16), 0, dp(16), dp(32))
        root.addView(trash, tlp)

        trash.setOnDragListener { v, ev ->
            when (ev.action) {
                DragEvent.ACTION_DRAG_ENTERED -> {
                    trashStyle(true)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    trashStyle(false)
                    true
                }
                DragEvent.ACTION_DRAG_LOCATION -> {
                    reportDragY(v, ev)
                    true
                }
                DragEvent.ACTION_DROP -> {
                    val dragged = ev.localState as? View
                    if (dragged != null) (dragged.parent as? ViewGroup)?.removeView(dragged)
                    true
                }
                else -> true
            }
        }

        root.setOnDragListener { v, ev ->
            when (ev.action) {
                DragEvent.ACTION_DRAG_STARTED -> {
                    dragActive = true
                    railForDrag = true
                    applyRail(true)
                    trash.animate().alpha(1f).setDuration(150).start()
                    true
                }
                DragEvent.ACTION_DRAG_LOCATION -> {
                    reportDragY(v, ev)
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    dragActive = false
                    scrollDir = 0
                    railForDrag = false
                    applyRail(true)
                    trash.animate().alpha(0f).setDuration(150).start()
                    val dragged = ev.localState as? View
                    if (dragged != null) dragged.alpha = 1f
                    persistFromViews()
                    root.post { render() }
                    true
                }
                else -> false
            }
        }

        setContentView(root)

        railOpen = sections.isEmpty()
        applyRail(false)
        swipe = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (Math.abs(velocityX) > dp(600) && Math.abs(dx) > dp(80) && Math.abs(dx) > Math.abs(dy) * 2) {
                    if (dx > 0 && !railOpen && e1.x > dp(28)) {
                        setRail(true)
                    } else if (dx < 0 && railOpen) {
                        setRail(false)
                    }
                }
                return false
            }
        })

        try {
            val f = IntentFilter()
            f.addAction(Intent.ACTION_PACKAGE_ADDED)
            f.addAction(Intent.ACTION_PACKAGE_REMOVED)
            f.addAction(Intent.ACTION_PACKAGE_CHANGED)
            f.addDataScheme("package")
            registerReceiver(pkgReceiver, f)
        } catch (e: Exception) {
        }
        loadCatalog(false, null)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(pkgReceiver)
        } catch (e: Exception) {
        }
        bg.shutdownNow()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::swipe.isInitialized) swipe.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (railOpen && sections.isNotEmpty()) {
            setRail(false)
        } else {
            super.onBackPressed()
        }
    }

    private fun setRail(open: Boolean) {
        railOpen = open
        applyRail(true)
    }

    // The rail slides in over the panel (dimming it) and slides out again. While an app is being
    // dragged it also peeks in, so its section icons can be used as drop targets.
    private fun applyRail(animated: Boolean) {
        val show = railOpen || railForDrag
        val tx = if (show) 0f else -dp(72).toFloat()
        val dim = if (railOpen && sections.isNotEmpty()) 1f else 0f
        scrim.isClickable = dim > 0f
        if (animated) {
            railScroll.animate().translationX(tx).setDuration(200).start()
            scrim.animate().alpha(dim).setDuration(200).start()
        } else {
            railScroll.translationX = tx
            scrim.alpha = dim
        }
    }

    private fun selectedSection(): Section? {
        for (s in sections) {
            if (s.id == selectedId) return s
        }
        val first = sections.firstOrNull()
        selectedId = first?.id
        return first
    }

    private fun render() {
        shownSection = selectedSection()
        renderRail()
        renderPanel()
    }

    private fun select(sec: Section) {
        railOpen = false
        applyRail(true)
        if (selectedId == sec.id) return
        selectedId = sec.id
        save()
        render()
        scroll.scrollTo(0, 0)
        content.alpha = 0f
        content.animate().alpha(1f).setDuration(160).start()
    }

    // ---------- left rail ----------

    private fun renderRail() {
        rail.removeAllViews()
        val sel = shownSection
        for (sec in sections) {
            rail.addView(railItem(sec, sec === sel), LinearLayout.LayoutParams(dp(72), dp(62)))
        }
        val add = TextView(this)
        add.text = "+"
        add.textSize = 26f
        add.typeface = Typeface.DEFAULT_BOLD
        add.setTextColor(Color.parseColor("#34D399"))
        add.gravity = Gravity.CENTER
        add.background = rounded(cCard, 26, cStroke)
        add.contentDescription = "New section"
        add.setOnClickListener { newSection() }
        val wrap = FrameLayout(this)
        wrap.addView(add, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER))
        rail.addView(wrap, LinearLayout.LayoutParams(dp(72), dp(62)))
    }

    private fun railItem(sec: Section, selected: Boolean): View {
        val accent = palette[sec.colorIdx % palette.size]
        val wrap = FrameLayout(this)
        wrap.contentDescription = sec.name

        val pill = View(this)
        pill.background = rounded(Color.WHITE, 2)
        pill.visibility = if (selected) View.VISIBLE else View.INVISIBLE
        wrap.addView(pill, FrameLayout.LayoutParams(dp(4), dp(30), Gravity.START or Gravity.CENTER_VERTICAL))

        val tv = TextView(this)
        tv.text = sec.icon
        tv.textSize = 24f
        tv.gravity = Gravity.CENTER
        tv.background = if (selected) {
            rounded(withAlpha(accent, 0x55), 18, accent, 2)
        } else {
            rounded(cCard, 26, cStroke)
        }
        wrap.addView(tv, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER))

        wrap.setOnClickListener { select(sec) }
        wrap.setOnLongClickListener {
            showSectionMenu(sec, tv)
            true
        }

        // Drop an app on a section icon to move it into that section.
        wrap.setOnDragListener { _, ev ->
            when (ev.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_ENTERED -> {
                    if (!selected) tv.animate().scaleX(1.2f).scaleY(1.2f).setDuration(120).start()
                    true
                }
                DragEvent.ACTION_DRAG_LOCATION -> {
                    scrollDir = 0
                    true
                }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    tv.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    true
                }
                DragEvent.ACTION_DROP -> {
                    tv.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    val dragged = ev.localState as? View
                    val pkg = dragged?.tag as? String
                    if (!selected && dragged != null && pkg != null) {
                        (dragged.parent as? ViewGroup)?.removeView(dragged)
                        if (pkg !in sec.apps) sec.apps.add(pkg)
                        Toast.makeText(this, "Moved to " + sec.name, Toast.LENGTH_SHORT).show()
                    }
                    true
                }
                else -> true
            }
        }
        return wrap
    }

    // ---------- right panel ----------

    private fun renderPanel() {
        content.removeAllViews()
        header.removeAllViews()
        grid = null
        missing.clear()

        val sec = shownSection
        if (sec == null) {
            header.addView(makeText(greetingText(), 12f, cDim))
            val t = makeText("Hub", 28f, Color.WHITE, true)
            t.setPadding(0, dp(4), 0, 0)
            header.addView(t)
            content.addView(emptyCard())
            firstRender = false
            return
        }

        val accent = palette[sec.colorIdx % palette.size]
        val pm = packageManager
        val innerW = resources.displayMetrics.widthPixels - dp(32)
        val cols = maxOf(3, minOf(6, innerW / dp(82)))
        val tileW = innerW / cols

        val g = GridLayout(this)
        g.columnCount = cols
        grid = g

        var count = 0
        var n = 0
        for (pkg in sec.apps) {
            val intent = pm.getLaunchIntentForPackage(pkg)
            if (intent == null) {
                missing.add(pkg)
                continue
            }
            val label: String
            try {
                label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            } catch (e: Exception) {
                missing.add(pkg)
                continue
            }
            val iv = ImageView(this)
            bindIcon(iv, pkg) {
                try {
                    pm.getActivityIcon(intent)
                } catch (e: Exception) {
                    pm.getApplicationIcon(pkg)
                }
            }
            val t = tile(label, tileW, iv, cStroke) { openApp(intent) }
            t.tag = pkg
            enableDrag(t)
            g.addView(t)
            if (firstRender) enter(t, n)
            n++
            count++
        }

        val plus = makeText("+", 26f, accent, true)
        plus.gravity = Gravity.CENTER
        val addTile = tile("Add", tileW, plus, withAlpha(accent, 0x66)) { showPicker(sec) }
        dropTarget(addTile)
        g.addView(addTile)
        if (firstRender) enter(addTile, n)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(4), 0, 0)

        val menu = menuButton()
        val menuLp = LinearLayout.LayoutParams(dp(44), dp(44))
        menuLp.rightMargin = dp(10)
        row.addView(menu, menuLp)

        val chip = TextView(this)
        chip.text = sec.icon
        chip.textSize = 20f
        chip.gravity = Gravity.CENTER
        chip.background = rounded(withAlpha(accent, 0x44), 14, accent)
        row.addView(chip, LinearLayout.LayoutParams(dp(44), dp(44)))

        val name = makeText(sec.name, 24f, Color.WHITE, true)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        name.setPadding(dp(10), 0, dp(8), 0)
        row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val more = makeText("\u00B7\u00B7\u00B7", 22f, cDim, true)
        more.gravity = Gravity.CENTER
        more.setPadding(dp(14), dp(8), dp(14), dp(8))
        more.contentDescription = "Section options"
        more.setOnClickListener { showSectionMenu(sec, more) }
        row.addView(more)
        header.addView(row)

        val apps = if (count == 1) "1 app" else "$count apps"
        val sub = makeText(greetingText() + "  \u00B7  " + apps, 13f, cDim)
        sub.setPadding(dp(4), dp(8), 0, 0)
        header.addView(sub)

        if (count == 0) {
            val none = makeText("Nothing here yet. Tap + to add apps.", 14f, cDim)
            none.setPadding(dp(4), dp(8), 0, dp(10))
            content.addView(none)
        }
        content.addView(g)
        if (count > 0) {
            val hint = makeText(
                "Hold an app to rearrange it, drop it on a section icon to move it, or on the bin to remove it",
                12f, cDim)
            hint.gravity = Gravity.CENTER_HORIZONTAL
            hint.setPadding(dp(8), dp(20), dp(8), 0)
            content.addView(hint)
        }
        firstRender = false
    }

    private fun enter(v: View, i: Int) {
        v.alpha = 0f
        v.translationY = dp(16).toFloat()
        v.animate().alpha(1f).translationY(0f).setStartDelay(minOf(i, 14) * 35L).setDuration(260).start()
    }

    private fun openApp(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn't open that app", Toast.LENGTH_SHORT).show()
        }
    }

    private fun emptyCard(): View {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(dp(20), dp(24), dp(20), dp(24))
        c.background = rounded(cCard, 24, cStroke)
        c.layoutParams = lpTop(24)
        val t = makeText("Make your first section", 20f, Color.WHITE, true)
        val d = makeText(
            "Group your apps into sections like Games, Tools or Homebrew, give each one an icon, then add the apps you use most.",
            14f, cDim)
        d.setPadding(0, dp(8), 0, dp(20))
        c.addView(t)
        c.addView(d)
        c.addView(button("New section", cAccent, Color.WHITE, 0) { newSection() })
        return c
    }

    private fun tile(label: String, tileW: Int, inner: View, stroke: Int, onClick: () -> Unit): LinearLayout {
        val t = LinearLayout(this)
        t.orientation = LinearLayout.VERTICAL
        t.gravity = Gravity.CENTER_HORIZONTAL
        t.setPadding(0, dp(8), 0, dp(8))
        val lp = GridLayout.LayoutParams()
        lp.width = tileW
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
        t.layoutParams = lp

        val cardSize = minOf(dp(66), tileW - dp(10))
        val card = FrameLayout(this)
        card.background = rounded(cCard, 20, stroke)
        card.layoutParams = LinearLayout.LayoutParams(cardSize, cardSize)
        inner.layoutParams = FrameLayout.LayoutParams(cardSize - dp(20), cardSize - dp(20), Gravity.CENTER)
        card.addView(inner)
        t.addView(card)

        val tv = makeText(label, 11f, Color.WHITE)
        tv.gravity = Gravity.CENTER
        tv.maxLines = 1
        tv.ellipsize = TextUtils.TruncateAt.END
        tv.setPadding(dp(2), dp(6), dp(2), 0)
        t.addView(tv)

        t.setOnClickListener {
            card.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).withEndAction {
                card.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
            onClick()
        }
        return t
    }

    // ---------- drag and drop ----------

    private fun dropTarget(t: View) {
        t.setOnDragListener { v, ev ->
            when (ev.action) {
                DragEvent.ACTION_DRAG_ENTERED -> {
                    val dragged = ev.localState as? View
                    if (dragged != null && dragged !== v) moveNear(dragged, v)
                    true
                }
                DragEvent.ACTION_DRAG_LOCATION -> {
                    reportDragY(v, ev)
                    true
                }
                else -> true
            }
        }
    }

    private fun enableDrag(t: View) {
        t.setOnLongClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            v.startDragAndDrop(
                ClipData.newPlainText("app", v.tag as String),
                View.DragShadowBuilder(v), v, 0
            )
            v.alpha = 0.3f
            true
        }
        dropTarget(t)
    }

    // Moves the dragged tile next to the tile it is hovering over.
    private fun moveNear(dragged: View, target: View) {
        val g = target.parent as? GridLayout ?: return
        val src = dragged.parent
        val to = g.indexOfChild(target)
        (src as? ViewGroup)?.removeView(dragged)
        // The "+" tile has no tag and always stays last, so land just before it.
        val idx = if (target.tag == null) g.childCount - 1 else minOf(to, g.childCount)
        g.addView(dragged, idx)
    }

    private fun reportDragY(v: View, ev: DragEvent) {
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val y = loc[1] + ev.y
        val h = resources.displayMetrics.heightPixels
        val dir = when {
            y < h * 0.14f -> -1
            y > h * 0.62f && y < h - dp(160) -> 1
            else -> 0
        }
        scrollDir = dir
        if (dir != 0 && !scrolling) {
            scrolling = true
            scroll.postOnAnimation(autoScroll)
        }
    }

    // ---------- section actions ----------

    private fun newSection() {
        showSectionDialog(null) { name, icon ->
            val used = HashSet<Int>()
            for (s in sections) used.add(s.colorIdx % palette.size)
            var c = sections.size % palette.size
            for (k in palette.indices) {
                if (k !in used) {
                    c = k
                    break
                }
            }
            val sec = Section(UUID.randomUUID().toString(), name, icon, c, ArrayList())
            sections.add(sec)
            selectedId = sec.id
            railOpen = false
            applyRail(true)
            save()
            render()
            showPicker(sec)
        }
    }

    private fun moveSection(sec: Section, delta: Int) {
        val i = sections.indexOf(sec)
        val j = i + delta
        if (i < 0 || j < 0 || j >= sections.size) return
        sections.removeAt(i)
        sections.add(j, sec)
        save()
        render()
    }

    private fun showSectionMenu(sec: Section, anchor: View) {
        val i = sections.indexOf(sec)
        val popup = PopupMenu(this, anchor)
        popup.menu.add(Menu.NONE, 1, Menu.NONE, "Edit name & icon")
        popup.menu.add(Menu.NONE, 2, Menu.NONE, "Add apps")
        popup.menu.add(Menu.NONE, 3, Menu.NONE, "Change color")
        if (i > 0) popup.menu.add(Menu.NONE, 4, Menu.NONE, "Move up")
        if (i < sections.size - 1) popup.menu.add(Menu.NONE, 5, Menu.NONE, "Move down")
        popup.menu.add(Menu.NONE, 6, Menu.NONE, "Delete section")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> showSectionDialog(sec) { n, ic ->
                    sec.name = n
                    sec.icon = ic
                    save()
                    render()
                }
                2 -> showPicker(sec)
                3 -> {
                    sec.colorIdx = (sec.colorIdx + 1) % palette.size
                    save()
                    render()
                }
                4 -> moveSection(sec, -1)
                5 -> moveSection(sec, 1)
                6 -> showConfirm(
                    "Delete \"${sec.name}\"?",
                    "Your apps stay installed. Only this section goes away.",
                    "Delete"
                ) {
                    sections.remove(sec)
                    if (sections.isEmpty()) {
                        railOpen = true
                        applyRail(true)
                    }
                    save()
                    render()
                }
            }
            true
        }
        popup.show()
    }

    // ---------- dialogs ----------

    private fun cardDialog(card: LinearLayout, keyboard: Boolean, widthFrac: Float): Dialog {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        card.background = rounded(Color.parseColor("#14141D"), 24, cStroke)
        card.setPadding(dp(20), dp(20), dp(20), dp(16))
        dialog.setContentView(card)
        val w = dialog.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout((resources.displayMetrics.widthPixels * widthFrac).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.CENTER)
            var mode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            if (keyboard) mode = mode or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            w.setSoftInputMode(mode)
        }
        return dialog
    }

    private fun buttonRow(left: View, right: View): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val leftLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        leftLp.rightMargin = dp(6)
        val rightLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        rightLp.leftMargin = dp(6)
        row.addView(left, leftLp)
        row.addView(right, rightLp)
        return row
    }

    // Name + icon dialog, used both to create a section and to edit one.
    private fun showSectionDialog(existing: Section?, onDone: (String, String) -> Unit) {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        val dialog = cardDialog(card, true, 0.92f)

        var chosen = existing?.icon ?: icons[41]
        var touched = existing != null

        val tt = makeText(if (existing == null) "New section" else "Edit section", 20f, Color.WHITE, true)
        tt.setPadding(0, 0, 0, dp(12))

        val input = EditText(this)
        input.setText(existing?.name ?: "")
        input.setSelection(input.text.length)
        input.hint = "Name, e.g. Games"
        input.setHintTextColor(cDim)
        input.setTextColor(Color.WHITE)
        input.background = rounded(cCard, 14, cStroke)
        input.setPadding(dp(16), dp(12), dp(16), dp(12))
        input.isSingleLine = true
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.imeOptions = EditorInfo.IME_ACTION_DONE
        input.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(24))

        val label = makeText("Icon", 13f, cDim)
        label.setPadding(dp(2), dp(16), 0, dp(8))

        val cells = ArrayList<TextView>()
        fun refresh() {
            for (c in cells) {
                if (c.text.toString() == chosen) {
                    c.background = rounded(withAlpha(cAccent, 0x55), 12, cAccent, 2)
                } else {
                    c.background = rounded(cCard, 12)
                }
            }
        }

        val iconGrid = GridLayout(this)
        iconGrid.columnCount = 7
        val cellSize = ((resources.displayMetrics.widthPixels * 0.92f).toInt() - dp(40)) / 7
        for (ic in icons) {
            val c = TextView(this)
            c.text = ic
            c.textSize = 22f
            c.gravity = Gravity.CENTER
            val lp = GridLayout.LayoutParams()
            lp.width = cellSize - dp(4)
            lp.height = cellSize - dp(4)
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
            c.layoutParams = lp
            c.setOnClickListener {
                chosen = ic
                touched = true
                refresh()
            }
            cells.add(c)
            iconGrid.addView(c)
        }
        refresh()

        val custom = EditText(this)
        custom.hint = "Or type your own emoji or letter"
        custom.setHintTextColor(cDim)
        custom.setTextColor(Color.WHITE)
        custom.background = rounded(cCard, 14, cStroke)
        custom.setPadding(dp(16), dp(12), dp(16), dp(12))
        custom.isSingleLine = true

        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                if (!touched) {
                    chosen = suggestIcon(s?.toString() ?: "")
                    refresh()
                }
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
        custom.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val glyph = firstGlyph(s?.toString() ?: "")
                if (glyph.isNotEmpty()) {
                    chosen = glyph
                    touched = true
                    refresh()
                }
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.addView(input)
        body.addView(label)
        body.addView(iconGrid)
        body.addView(custom, lpTop(8))
        val sv = ScrollView(this)
        sv.isVerticalScrollBarEnabled = false
        sv.addView(body)

        val cancel = button("Cancel", cCard, cDim, cStroke) { dialog.dismiss() }
        val go = button(if (existing == null) "Create" else "Save", cAccent, Color.WHITE, 0) {
            val name = input.text.toString().trim()
            if (name.isNotEmpty()) {
                dialog.dismiss()
                onDone(name, chosen)
            }
        }

        card.addView(tt)
        card.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        card.addView(buttonRow(cancel, go), lpTop(14))
        input.requestFocus()
        dialog.show()
    }

    private fun showConfirm(title: String, msg: String, action: String, onYes: () -> Unit) {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        val dialog = cardDialog(card, false, 0.88f)

        val tt = makeText(title, 20f, Color.WHITE, true)
        val mm = makeText(msg, 14f, cDim)
        mm.setPadding(0, dp(8), 0, dp(18))

        val cancel = button("Cancel", cCard, cDim, cStroke) { dialog.dismiss() }
        val yes = button(action, Color.parseColor("#5A1F2E"), Color.parseColor("#FF9AAA"), Color.parseColor("#7A2A3A")) {
            dialog.dismiss()
            onYes()
        }

        card.addView(tt)
        card.addView(mm)
        card.addView(buttonRow(cancel, yes))
        dialog.show()
    }

    // The list of apps loads in the background; the sheet opens instantly.
    private fun showPicker(sec: Section) {
        val current: List<String> = sec.apps.toList()
        val selected = current.toMutableSet()
        var all: List<Entry> = emptyList()
        var shown: List<Entry> = emptyList()
        var ready = false
        var query = ""

        // Which other sections already hold an app, so duplicates are easy to spot.
        val elsewhere = HashMap<String, String>()
        for (o in sections) {
            if (o === sec) continue
            for (p in o.apps) {
                val prev = elsewhere[p]
                elsewhere[p] = if (prev == null) o.name else prev + ", " + o.name
            }
        }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val sheet = LinearLayout(this)
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(dp(20), dp(20), dp(20), dp(12))
        val r = dp(28).toFloat()
        val sheetBg = GradientDrawable()
        sheetBg.setColor(Color.parseColor("#14141D"))
        sheetBg.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        sheet.background = sheetBg

        val title = makeText("Add apps to ${sec.name}", 20f, Color.WHITE, true)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        title.setPadding(0, 0, 0, dp(12))

        val search = EditText(this)
        search.hint = "Search apps"
        search.setHintTextColor(cDim)
        search.setTextColor(Color.WHITE)
        search.background = rounded(cCard, 14, cStroke)
        search.setPadding(dp(16), dp(12), dp(16), dp(12))
        search.isSingleLine = true
        search.inputType = InputType.TYPE_CLASS_TEXT

        val status = makeText("Loading apps...", 14f, cDim)
        status.gravity = Gravity.CENTER
        status.setPadding(0, dp(28), 0, dp(12))

        val list = ListView(this)
        list.divider = null
        list.dividerHeight = 0
        list.setSelector(ColorDrawable(Color.TRANSPARENT))

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = shown.size
            override fun getItem(position: Int): Any = shown[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val e = shown[position]
                val row: View
                val h: Row
                if (convertView == null) {
                    val r2 = LinearLayout(this@MainActivity)
                    r2.orientation = LinearLayout.HORIZONTAL
                    r2.gravity = Gravity.CENTER_VERTICAL
                    r2.setPadding(dp(4), dp(10), dp(4), dp(10))
                    val iv = ImageView(this@MainActivity)
                    iv.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                    val names = LinearLayout(this@MainActivity)
                    names.orientation = LinearLayout.VERTICAL
                    names.setPadding(dp(14), 0, dp(8), 0)
                    names.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    val nameTv = makeText("", 16f, Color.WHITE)
                    val subTv = makeText("", 11f, cDim)
                    names.addView(nameTv)
                    names.addView(subTv)
                    val cb = CheckBox(this@MainActivity)
                    cb.isClickable = false
                    cb.isFocusable = false
                    r2.addView(iv)
                    r2.addView(names)
                    r2.addView(cb)
                    h = Row(iv, nameTv, subTv, cb)
                    r2.tag = h
                    row = r2
                } else {
                    row = convertView
                    h = convertView.tag as Row
                }
                h.name.text = e.label
                val other = elsewhere[e.pkg]
                if (other != null) {
                    h.sub.text = "Also in $other"
                    h.sub.visibility = View.VISIBLE
                } else {
                    h.sub.visibility = View.GONE
                }
                h.check.isChecked = e.pkg in selected
                bindIcon(h.icon, e.pkg) { e.ri.loadIcon(packageManager) }
                return row
            }
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            val e = shown[pos]
            if (!selected.add(e.pkg)) selected.remove(e.pkg)
            adapter.notifyDataSetChanged()
        }

        fun applyFilter() {
            shown = if (query.isEmpty()) all else all.filter { it.label.contains(query, ignoreCase = true) }
            if (!ready) {
                status.text = "Loading apps..."
                status.visibility = View.VISIBLE
            } else if (shown.isEmpty()) {
                status.text = "No apps found"
                status.visibility = View.VISIBLE
            } else {
                status.visibility = View.GONE
            }
            adapter.notifyDataSetChanged()
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim().orEmpty()
                applyFilter()
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        val done = makeText("Done", 16f, Color.WHITE, true)
        done.gravity = Gravity.CENTER
        done.background = rounded(cAccent, 16)
        done.setPadding(dp(16), dp(14), dp(16), dp(14))
        done.setOnClickListener {
            val ordered = current.filter { it in selected } +
                all.map { it.pkg }.filter { it in selected && it !in current }
            sec.apps.clear()
            sec.apps.addAll(ordered)
            save()
            dialog.dismiss()
            render()
        }

        sheet.addView(title)
        sheet.addView(search)
        sheet.addView(status)
        val listLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        listLp.topMargin = dp(8)
        sheet.addView(list, listLp)
        sheet.addView(done, lpTop(12))

        dialog.setContentView(sheet)
        val sheetHeight = (resources.displayMetrics.heightPixels * 0.85).toInt()
        val w = dialog.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setGravity(Gravity.BOTTOM)
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, sheetHeight)
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()

        applyFilter()
        loadCatalog(false) {
            all = catalog ?: emptyList()
            ready = true
            applyFilter()
        }
    }
}
