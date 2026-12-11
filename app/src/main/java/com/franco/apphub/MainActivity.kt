package com.franco.apphub

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.Menu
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
import java.util.Calendar
import java.util.UUID

class MainActivity : Activity() {

    private class Entry(val pkg: String, val label: String, val icon: Drawable)

    private class Section(
        val id: String,
        var name: String,
        var colorIdx: Int,
        var collapsed: Boolean,
        val apps: MutableList<String>
    )

    private val sections = ArrayList<Section>()
    private val grids = HashMap<String, GridLayout>()
    private val missing = HashSet<String>()

    private lateinit var root: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var box: LinearLayout
    private lateinit var greeting: TextView
    private lateinit var hint: TextView
    private lateinit var trash: TextView

    private var firstRender = true
    private var dragActive = false
    private var scrollDir = 0
    private var scrolling = false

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

    // Keeps the page scrolling while an app tile is being dragged near the top/bottom.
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

    private fun rounded(color: Int, radiusDp: Int, strokeColor: Int = 0): GradientDrawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.RECTANGLE
        g.cornerRadius = dp(radiusDp).toFloat()
        g.setColor(color)
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor)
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

    // ---------- storage ----------

    private fun load() {
        sections.clear()
        val raw = getSharedPreferences("hub", MODE_PRIVATE).getString("data", null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val apps = ArrayList<String>()
                val a = o.optJSONArray("apps")
                if (a != null) {
                    for (j in 0 until a.length()) apps.add(a.getString(j))
                }
                sections.add(
                    Section(
                        o.getString("id"),
                        o.optString("name", "Section"),
                        o.optInt("color", 0),
                        o.optBoolean("collapsed", false),
                        apps
                    )
                )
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
            o.put("color", s.colorIdx)
            o.put("collapsed", s.collapsed)
            val a = JSONArray()
            for (p in s.apps) a.put(p)
            o.put("apps", a)
            arr.put(o)
        }
        getSharedPreferences("hub", MODE_PRIVATE).edit().putString("data", arr.toString()).apply()
    }

    // After a drag: the tiles on screen are the truth. Apps that are only hidden because
    // they are currently uninstalled stay remembered at the end of their section.
    private fun persistFromViews() {
        for (sec in sections) {
            val g = grids[sec.id] ?: continue
            val shown = ArrayList<String>()
            for (i in 0 until g.childCount) {
                val p = g.getChildAt(i).tag as? String
                if (p != null && p !in shown) shown.add(p)
            }
            val keep = sec.apps.filter { it in missing && it !in shown }
            sec.apps.clear()
            sec.apps.addAll(shown)
            sec.apps.addAll(keep)
        }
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

        scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20), dp(48), dp(20), dp(140))

        greeting = makeText("", 14f, cDim)
        val title = makeText("Your apps", 30f, Color.WHITE, true)
        title.setPadding(0, dp(4), 0, dp(6))

        box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL

        hint = makeText("", 12f, cDim)
        hint.gravity = Gravity.CENTER_HORIZONTAL
        hint.setPadding(0, dp(20), 0, 0)

        col.addView(greeting)
        col.addView(title)
        col.addView(box)
        col.addView(hint)
        scroll.addView(col)
        root.addView(scroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        trash = makeText("Drop here to remove", 14f, Color.parseColor("#FF9AAA"), true)
        trash.gravity = Gravity.CENTER
        trash.alpha = 0f
        trashStyle(false)
        val tlp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(64), Gravity.BOTTOM)
        tlp.setMargins(dp(24), 0, dp(24), dp(32))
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
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        greeting.text = greetingText()
        box.removeAllViews()
        grids.clear()
        missing.clear()

        if (sections.isEmpty()) {
            box.addView(emptyCard())
            hint.text = ""
            firstRender = false
            return
        }

        val pm = packageManager
        val tileW = (resources.displayMetrics.widthPixels - dp(40)) / 4
        var n = 0
        var total = 0

        for (sec in sections) {
            val accent = palette[sec.colorIdx % palette.size]

            val wrap = LinearLayout(this)
            wrap.orientation = LinearLayout.VERTICAL
            box.addView(wrap, lpTop(14))

            val grid = GridLayout(this)
            grid.columnCount = 4
            grid.visibility = if (sec.collapsed) View.GONE else View.VISIBLE
            grids[sec.id] = grid

            var count = 0
            for (pkg in sec.apps) {
                val intent = pm.getLaunchIntentForPackage(pkg)
                if (intent == null) {
                    missing.add(pkg)
                    continue
                }
                val label: String
                val icon: Drawable
                try {
                    label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                    icon = pm.getApplicationIcon(pkg)
                } catch (e: Exception) {
                    missing.add(pkg)
                    continue
                }
                val iv = ImageView(this)
                iv.setImageDrawable(icon)
                val t = tile(label, tileW, iv, cStroke) { openApp(intent) }
                t.tag = pkg
                enableDrag(t)
                grid.addView(t)
                if (firstRender) enter(t, n)
                n++
                count++
                total++
            }

            val plus = makeText("+", 26f, accent, true)
            plus.gravity = Gravity.CENTER
            val addTile = tile("Add", tileW, plus, withAlpha(accent, 0x66)) { showPicker(sec) }
            dropTarget(addTile)
            grid.addView(addTile)
            if (firstRender) enter(addTile, n)
            n++

            wrap.addView(buildHeader(sec, accent, count, grid))
            wrap.addView(grid)
        }

        box.addView(button("+  New section", cCard, cAccent, cStroke) { newSection() }, lpTop(22))
        if (total == 0) {
            hint.text = "Tap + in a section to add your first apps"
        } else {
            hint.text = "Hold an app to rearrange it, move it to another section, or remove it"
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
            "Group your apps into sections like Games, Tools or Homebrew, then add the ones you use most.",
            14f, cDim)
        d.setPadding(0, dp(8), 0, dp(20))
        c.addView(t)
        c.addView(d)
        c.addView(button("New section", cAccent, Color.WHITE, 0) { newSection() })
        return c
    }

    private fun tile(label: String, tileW: Int, content: View, stroke: Int, onClick: () -> Unit): LinearLayout {
        val t = LinearLayout(this)
        t.orientation = LinearLayout.VERTICAL
        t.gravity = Gravity.CENTER_HORIZONTAL
        t.setPadding(0, dp(8), 0, dp(8))
        val lp = GridLayout.LayoutParams()
        lp.width = tileW
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
        t.layoutParams = lp

        val card = FrameLayout(this)
        card.background = rounded(cCard, 20, stroke)
        card.layoutParams = LinearLayout.LayoutParams(dp(62), dp(62))
        content.layoutParams = FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER)
        card.addView(content)
        t.addView(card)

        val tv = makeText(label, 11f, Color.WHITE)
        tv.gravity = Gravity.CENTER
        tv.maxLines = 1
        tv.ellipsize = TextUtils.TruncateAt.END
        tv.setPadding(dp(4), dp(7), dp(4), 0)
        t.addView(tv)

        t.setOnClickListener {
            card.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).withEndAction {
                card.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
            onClick()
        }
        return t
    }

    private fun buildHeader(sec: Section, accent: Int, count: Int, grid: GridLayout): View {
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(4), dp(6), 0, dp(6))

        val bar = View(this)
        bar.background = rounded(accent, 2)
        val barLp = LinearLayout.LayoutParams(dp(4), dp(20))
        barLp.rightMargin = dp(10)
        header.addView(bar, barLp)

        val name = makeText(sec.name, 17f, Color.WHITE, true)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        header.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val cnt = makeText(count.toString(), 12f, cDim)
        cnt.setPadding(dp(8), 0, dp(4), 0)
        header.addView(cnt)

        val chev = makeText(if (sec.collapsed) "▸" else "▾", 16f, cDim)
        chev.setPadding(dp(8), 0, dp(8), 0)
        header.addView(chev)

        val more = makeText("···", 18f, cDim, true)
        more.gravity = Gravity.CENTER
        more.setPadding(dp(12), dp(6), dp(12), dp(6))
        more.contentDescription = "Section options"
        more.setOnClickListener { showSectionMenu(sec, more) }
        header.addView(more)

        header.setOnClickListener {
            sec.collapsed = !sec.collapsed
            grid.visibility = if (sec.collapsed) View.GONE else View.VISIBLE
            chev.text = if (sec.collapsed) "▸" else "▾"
            save()
        }

        // Drop an app on a section title to move it there (works for collapsed sections too).
        header.setOnDragListener { v, ev ->
            when (ev.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_ENTERED -> {
                    v.background = rounded(withAlpha(accent, 0x33), 12)
                    true
                }
                DragEvent.ACTION_DRAG_LOCATION -> {
                    reportDragY(v, ev)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    v.background = null
                    true
                }
                DragEvent.ACTION_DROP -> {
                    v.background = null
                    val dragged = ev.localState as? View
                    val pkg = dragged?.tag as? String
                    if (dragged != null && pkg != null && dragged.parent !== grid) {
                        (dragged.parent as? ViewGroup)?.removeView(dragged)
                        if (!hasTile(grid, pkg)) grid.addView(dragged, maxOf(grid.childCount - 1, 0))
                    }
                    true
                }
                else -> true
            }
        }
        return header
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

    private fun hasTile(g: GridLayout, pkg: String): Boolean {
        for (i in 0 until g.childCount) {
            if (g.getChildAt(i).tag == pkg) return true
        }
        return false
    }

    // Moves the dragged tile next to the tile it is hovering over, in any section.
    private fun moveNear(dragged: View, target: View) {
        val g = target.parent as? GridLayout ?: return
        val pkg = dragged.tag as? String ?: return
        val src = dragged.parent
        if (src !== g && hasTile(g, pkg)) return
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
        showPrompt("New section", "", "Create") { name ->
            val used = HashSet<Int>()
            for (s in sections) used.add(s.colorIdx % palette.size)
            var c = sections.size % palette.size
            for (k in palette.indices) {
                if (k !in used) {
                    c = k
                    break
                }
            }
            val sec = Section(UUID.randomUUID().toString(), name, c, false, ArrayList())
            sections.add(sec)
            save()
            render()
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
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
        popup.menu.add(Menu.NONE, 1, Menu.NONE, "Rename")
        popup.menu.add(Menu.NONE, 2, Menu.NONE, "Add apps")
        popup.menu.add(Menu.NONE, 3, Menu.NONE, "Change color")
        if (i > 0) popup.menu.add(Menu.NONE, 4, Menu.NONE, "Move up")
        if (i < sections.size - 1) popup.menu.add(Menu.NONE, 5, Menu.NONE, "Move down")
        popup.menu.add(Menu.NONE, 6, Menu.NONE, "Delete section")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> showPrompt("Rename section", sec.name, "Save") { n ->
                    sec.name = n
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
                    save()
                    render()
                }
            }
            true
        }
        popup.show()
    }

    // ---------- dialogs ----------

    private fun cardDialog(card: LinearLayout, keyboard: Boolean): Dialog {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        card.background = rounded(Color.parseColor("#14141D"), 24, cStroke)
        card.setPadding(dp(20), dp(20), dp(20), dp(16))
        dialog.setContentView(card)
        val w = dialog.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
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

    private fun showPrompt(title: String, initial: String, action: String, onDone: (String) -> Unit) {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        val dialog = cardDialog(card, true)

        val tt = makeText(title, 20f, Color.WHITE, true)
        tt.setPadding(0, 0, 0, dp(14))

        val input = EditText(this)
        input.setText(initial)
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

        val cancel = button("Cancel", cCard, cDim, cStroke) { dialog.dismiss() }
        val go = button(action, cAccent, Color.WHITE, 0) {
            val name = input.text.toString().trim()
            if (name.isNotEmpty()) {
                dialog.dismiss()
                onDone(name)
            }
        }
        input.setOnEditorActionListener { _, _, _ ->
            go.performClick()
            true
        }

        card.addView(tt)
        card.addView(input)
        card.addView(buttonRow(cancel, go), lpTop(16))
        input.requestFocus()
        dialog.show()
    }

    private fun showConfirm(title: String, msg: String, action: String, onYes: () -> Unit) {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        val dialog = cardDialog(card, false)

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

    private fun showPicker(sec: Section) {
        val pm = packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val all = pm.queryIntentActivities(main, 0)
            .map { Entry(it.activityInfo.packageName, it.loadLabel(pm).toString(), it.loadIcon(pm)) }
            .filter { it.pkg != packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
        val current: List<String> = sec.apps.toList()
        val selected = current.toMutableSet()
        var shown: List<Entry> = all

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
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#14141D"))
        bg.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        sheet.background = bg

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
                val row = LinearLayout(this@MainActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(4), dp(10), dp(4), dp(10))
                val iv = ImageView(this@MainActivity)
                iv.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                iv.setImageDrawable(e.icon)
                val names = LinearLayout(this@MainActivity)
                names.orientation = LinearLayout.VERTICAL
                names.setPadding(dp(14), 0, dp(8), 0)
                names.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                names.addView(makeText(e.label, 16f, Color.WHITE))
                val other = elsewhere[e.pkg]
                if (other != null) names.addView(makeText("Also in $other", 11f, cDim))
                val cb = CheckBox(this@MainActivity)
                cb.isChecked = e.pkg in selected
                cb.isClickable = false
                cb.isFocusable = false
                row.addView(iv)
                row.addView(names)
                row.addView(cb)
                return row
            }
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            val e = shown[pos]
            if (!selected.add(e.pkg)) selected.remove(e.pkg)
            adapter.notifyDataSetChanged()
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim().orEmpty()
                shown = if (q.isEmpty()) all else all.filter { it.label.contains(q, ignoreCase = true) }
                adapter.notifyDataSetChanged()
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
        val listLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        listLp.topMargin = dp(12)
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
    }
}
