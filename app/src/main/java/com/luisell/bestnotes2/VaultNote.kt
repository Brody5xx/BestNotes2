package com.luisell.bestnotes2

import android.app.Activity
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject

/**
 * 🔒 Nota secreta de la bóveda, escrita IGUAL que una nota normal:
 * pantalla completa, título grande, negrita/cursiva/subrayado, colores, resaltar, listas, ☑ pendientes,
 * deshacer y rehacer. Todo se guarda cifrado dentro de la bóveda (nunca en las notas normales).
 *
 * Se guarda en el elemento de la bóveda:
 *  - "title" y "note" (texto simple: para buscar y para la vista previa de la lista),
 *  - "tr" (estilos del título) y "body" (la nota con estilos, igual que las notas normales).
 */
class VaultNote(
    private val act: Activity,
    private val item: JSONObject,
    private val isNew: Boolean,
    private val onSave: (JSONObject) -> Unit,
    private val onDelete: (() -> Unit)?,
    private val onClosed: () -> Unit,
) : EditorView.Host {

    val view: FrameLayout = FrameLayout(act)
    private lateinit var title: TitleEdit
    private lateinit var editor: EditorView
    private lateinit var scroll: ScrollView
    private lateinit var undoBtn: IconView
    private lateinit var redoBtn: IconView
    private val toolBtns = HashMap<String, View>()
    private lateinit var colorDot: View
    private var dirty = false
    private var loaded = false
    private var closed = false

    // ↩️ deshacer / rehacer
    private val history = ArrayList<String>()
    private var hIdx = -1
    private val snapRun = Runnable { snapshot() }

    init { build() }

    private fun dp(v: Int) = act.dp(v)

    private fun build() {
        view.background = Glass.background(act)
        view.isClickable = true                      // que los toques no pasen a la lista de atrás
        view.elevation = dp(24).toFloat()             // encima de todo (también del botón ＋ de la bóveda)
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        view.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        // Arriba: ← · 🔒 Nota secreta · [deshacer · rehacer] · ⋮
        val top = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(6), dp(4), dp(6)) }
        fun small(v: View) = v.apply { layoutParams = lp(dp(39), dp(39)).apply { marginStart = dp(2); marginEnd = dp(2) } }
        top.addView(small(act.glassBtn(Icons.BACK) { close() }))
        top.addView(act.tv("🔒 " + L.t("vNote"), 14f, T.muted, true).apply { setPadding(dp(8), 0, 0, 0); maxLines = 1 }, lp(0, WRAP, 1f))
        val pill = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = Glass.make(act, 22f); setPadding(dp(2), 0, dp(2), 0) }
        undoBtn = act.iconBtn(Icons.UNDO, 10.5f) { v -> pop(v); undo() }.apply { layoutParams = lp(dp(36), dp(39)) }
        redoBtn = act.iconBtn(MoreIcons.REDO, 10.5f) { v -> pop(v); redo() }.apply { layoutParams = lp(dp(36), dp(39)) }
        pill.addView(undoBtn); pill.addView(redoBtn)
        top.addView(pill, lp(WRAP, dp(39)).apply { marginEnd = dp(2) })
        top.addView(small(act.glassBtn(MoreIcons.DOTS_V) { v -> v.animate().rotationBy(90f).setDuration(300).start(); menu() }))
        col.addView(top, lp(MATCH, WRAP))

        // La nota: título grande + el mismo editor de las notas normales
        scroll = ScrollView(act).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val page = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        title = TitleEdit(act).apply {
            background = null
            hint = L.t("titlePh"); setHintTextColor(T.faint); setTextColor(T.text)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f)
            typeface = Typeface.DEFAULT_BOLD
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(dp(18), dp(6), dp(18), dp(6))
        }
        page.addView(title, lp(MATCH, WRAP))
        editor = EditorView(act, this)
        page.addView(editor, lp(MATCH, WRAP))
        // tocar lo vacío de abajo = seguir escribiendo al final
        page.addView(View(act).apply { setOnClickListener { editor.focusLastText() } }, lp(MATCH, 0, 1f))
        scroll.addView(page, FrameLayout.LayoutParams(MATCH, WRAP))
        col.addView(scroll, lp(MATCH, 0, 1f))

        // Abajo: la barra de vidrio con los estilos (igual que en las notas)
        val bar = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(2), dp(4), dp(2)) }
        fun tool(key: String, icon: Int, a: () -> Unit) {
            val b = act.iconBtn(icon, 10f) { v -> pop(v); a() }
            toolBtns[key] = b; bar.addView(b, lp(0, dp(48), 1f))
        }
        tool("b", MoreIcons.BOLD) { style { s -> s.copy(b = !cur().b) } }
        tool("i", MoreIcons.ITALIC) { style { s -> s.copy(i = !cur().i) } }
        tool("u", MoreIcons.UNDERLINE) { style { s -> s.copy(u = !cur().u) } }
        tool("hi", MoreIcons.HILITE) { pickColor(true) }
        val colorCell = FrameLayout(act).apply { setOnClickListener { pop(colorDot); pickColor(false) } }
        colorDot = View(act).apply { background = roundBg(T.text, dp(13).toFloat(), 0x55000000, dp(1)) }
        colorCell.addView(colorDot, FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER))
        bar.addView(colorCell, lp(0, dp(48), 1f))
        bar.addView(View(act).apply { setBackgroundColor(tw(0x33)) }, lp(dp(1), dp(28)))
        tool("ul", MoreIcons.BULLETS) { editor.toggleList("ul") }
        tool("ol", MoreIcons.NUMBERS) { editor.toggleList("ol") }
        tool("check", MoreIcons.CHECKBOX) { editor.toggleList("check") }
        val bottom = FrameLayout(act).apply { background = Glass.make(act, 26f, strong = true); setPadding(dp(4), dp(2), dp(4), dp(2)) }
        bottom.addView(bar, FrameLayout.LayoutParams(MATCH, WRAP))
        col.addView(bottom, lp(MATCH, WRAP).apply { setMargins(dp(8), dp(4), dp(8), dp(8)) })

        // lo que ya tenía la nota (las notas viejas de la bóveda solo tenían texto simple)
        title.setText(item.optJSONArray("tr")?.let { Rich.build(runsFromJson(it)) } ?: item.optString("title"))
        val blocks = item.optString("body").takeIf { it.isNotEmpty() }?.let { try { blocksFromJson(it) } catch (_: Exception) { null } }
            ?: mutableListOf<Block>(Block.Text(item.optString("note").takeIf { it.isNotEmpty() }?.let { mutableListOf(Run(it)) } ?: ArrayList()))
        editor.setBlocks(if (blocks.isEmpty()) mutableListOf<Block>(Block.Text()) else blocks)
        title.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable) {
                // Enter en el título: baja al texto
                val nl = s.indexOf('\n')
                if (nl >= 0) { s.delete(nl, nl + 1); editor.views.firstOrNull()?.focusAt(0, 0); return }
                onDirty()
            }
        })
        title.setOnFocusChangeListener { _, has -> if (has) onFocusEdit(title) }
        title.onCursor = { onFocusEdit(it) }
        title.onEdit = { onDirty() }
        loaded = true
        snapshot()

        // ✨ entra deslizándose desde abajo
        view.alpha = 0f; view.translationY = dp(40).toFloat()
        view.animate().alpha(1f).translationY(0f).setDuration(300).setInterpolator(android.view.animation.DecelerateInterpolator(1.8f)).start()
        view.post {
            if (isNew) { title.requestFocus(); showKeyboard(title) }
        }
    }

    private fun pop(v: View) { v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(70).withEndAction { v.animate().scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start() }.start() }

    /* ---------- estilos (igual que en las notas: si TODO lo seleccionado lo tiene, se quita; si no, se pone) ---------- */
    private fun target(): RichEdit? = if (title.hasFocus()) title else editor.focused

    private fun cur(): St {
        val e = target() ?: return St.PLAIN
        val a = minOf(e.selectionStart, e.selectionEnd); val b = maxOf(e.selectionStart, e.selectionEnd)
        if (a !in 0 until b || b > e.text.length) return e.currentStyle()
        val runs = Rich.runs(e.text, a, b)
        val rs = runs.filter { it.text.isNotBlank() }.ifEmpty { runs }
        if (rs.isEmpty()) return e.currentStyle()
        val f = rs.first().st
        fun <T> same(g: (St) -> T, none: T): T = g(f).let { v -> if (rs.all { g(it.st) == v }) v else none }
        return St(b = rs.all { it.st.b }, i = rs.all { it.st.i }, u = rs.all { it.st.u }, s = rs.all { it.st.s },
            size = same({ it.size }, 0), color = same({ it.color }, 0), bg = same({ it.bg }, 0), o = same({ it.o }, 0))
    }

    /** Solo cambia lo que el botón cambia (no pisa los demás estilos de cada letra). */
    private fun change(c: St, fn: (St) -> St): (St) -> St {
        val p1 = St(b = true, i = true, u = true, s = true, size = 77, color = 0x12345678, bg = 0x23456789, o = 0x3456789A)
        val f0 = fn(St.PLAIN); val f1 = fn(p1); val next = fn(c)
        return { s ->
            var r = s
            if (f0.b == f1.b) r = r.copy(b = f0.b) else if (next.b != c.b) r = r.copy(b = next.b)
            if (f0.i == f1.i) r = r.copy(i = f0.i) else if (next.i != c.i) r = r.copy(i = next.i)
            if (f0.u == f1.u) r = r.copy(u = f0.u) else if (next.u != c.u) r = r.copy(u = next.u)
            if (f0.s == f1.s) r = r.copy(s = f0.s) else if (next.s != c.s) r = r.copy(s = next.s)
            if (f0.size == f1.size) r = r.copy(size = f0.size) else if (next.size != c.size) r = r.copy(size = next.size)
            if (f0.color == f1.color) r = r.copy(color = f0.color) else if (next.color != c.color) r = r.copy(color = next.color)
            if (f0.bg == f1.bg) r = r.copy(bg = f0.bg) else if (next.bg != c.bg) r = r.copy(bg = next.bg)
            if (f0.o == f1.o) r = r.copy(o = f0.o) else if (next.o != c.o) r = r.copy(o = next.o)
            r
        }
    }

    private var liveMode = false
    private fun style(live: Boolean = false, fn: (St) -> St) {
        val e = target() ?: return
        val a = minOf(e.selectionStart, e.selectionEnd); val b = maxOf(e.selectionStart, e.selectionEnd)
        val sel = a in 0 until b
        if (sel && !live && !liveMode) snapshot()
        e.applyStyle(change(e.currentStyle(), fn))
        dirty = true; onDirty()
        if (sel && !live) {
            if (!liveMode) snapshot()
            val f = fn(St.PLAIN)
            val col = listOf(f.color, f.bg, f.o).firstOrNull { it != 0 }?.let { it or 0xFF000000.toInt() } ?: (if (T.light) 0xFF8B7CFF.toInt() else 0xFFFFFFFF.toInt())
            e.brush(a, b, col)
        }
        e.post { paintTools() }
    }

    private fun pickColor(hi: Boolean) {
        val e = target() ?: run { editor.focusLastText(); target() } ?: return
        val c = cur()
        val a0 = minOf(e.selectionStart, e.selectionEnd); val b0 = maxOf(e.selectionStart, e.selectionEnd)
        val before = Rich.runs(e.text)
        snapshot(); liveMode = true
        fun sel() {
            if (!e.hasFocus()) e.requestFocus()
            if (a0 in 0 until b0 && b0 <= e.text.length && (e.selectionStart != a0 || e.selectionEnd != b0)) e.setSelection(a0, b0)
        }
        val f: (St, Int) -> St = if (hi) { s, col -> s.copy(bg = if (col == 0) 0 else (col and 0xFFFFFF) or 0x73000000) } else { s, col -> s.copy(color = col) }
        val cancel: (Boolean) -> Unit = { touched ->
            liveMode = false
            if (touched && runsPlain(before) == e.text.toString()) { Rich.restyle(e.text, before); e.invalidate(); paintTools() }
        }
        val start = if (hi) (if (c.bg != 0) c.bg or 0xFF000000.toInt() else 0) else c.color
        val presets = if (hi) T.hiliteColors.map { it or 0xFF000000.toInt() }.toIntArray() else T.textColors
        act.pickColor(L.t(if (hi) "hilite" else "textColor"), start, presets, { col -> sel(); style(live = true) { s -> f(s, col) } }, cancel) { col ->
            liveMode = false; sel(); style { s -> f(s, col) }
        }
    }

    private fun paintTools() {
        val e = target()
        val st = if (e != null && e.selectionStart != e.selectionEnd) cur() else e?.currentStyle() ?: St.PLAIN
        fun on(k: String, v: Boolean) {
            val b = toolBtns[k] ?: return
            if (b.tag == v) return
            b.tag = v
            b.background = if (v) roundBg(tw(0x33), dp(22).toFloat()) else null
        }
        on("b", st.b); on("i", st.i); on("u", st.u); on("hi", st.bg != 0)
        val kind = e?.let { ed -> editor.views.firstOrNull { it.edits().contains(ed) }?.block as? Block.ListB }?.kind
        on("check", kind == "check"); on("ul", kind == "ul"); on("ol", kind == "ol")
        val dotC = if (st.color != 0) st.color else T.text
        if (colorDot.tag != dotC) { colorDot.tag = dotC; colorDot.background = roundBg(dotC, dp(13).toFloat(), 0x55000000, dp(1)) }
    }

    /* ---------- deshacer / rehacer ---------- */
    private fun state(): String {
        editor.flushAll()
        return JSONObject().put("tr", runsJson(Rich.runs(title.text))).put("b", blocksJson(editor.blocks)).toString()
    }
    private fun snapshot() {
        view.removeCallbacks(snapRun)
        if (!loaded) return
        val s = state()
        if (hIdx >= 0 && history[hIdx] == s) return
        while (history.size > hIdx + 1) history.removeAt(history.size - 1)
        history.add(s); hIdx = history.size - 1
        if (history.size > 150) { history.removeAt(0); hIdx-- }
        paintUndo()
    }
    private fun restore(s: String) {
        val o = JSONObject(s)
        loaded = false
        title.setText(Rich.build(runsFromJson(o.optJSONArray("tr"))))
        editor.setBlocks(blocksFromJson(o.optString("b")))
        loaded = true
        dirty = true
        paintUndo()
    }
    private fun undo() { snapshot(); if (hIdx <= 0) return; hIdx--; restore(history[hIdx]) }
    private fun redo() { if (hIdx >= history.size - 1) return; hIdx++; restore(history[hIdx]) }
    private fun paintUndo() {
        undoBtn.alpha = if (hIdx > 0) 1f else 0.35f
        redoBtn.alpha = if (hIdx < history.size - 1) 1f else 0.35f
    }

    /* ---------- ⋮ ---------- */
    private fun menu() {
        val sh = Sheet(act, "🔒 " + L.t("vNote"), null)
        sh.item(MoreIcons.COPY, L.t("copy"), Sheet.TEAL) {
            editor.flushAll()
            val txt = (title.text.toString() + "\n" + blocksPlain(editor.blocks)).trim()
            val cm = act.getSystemService(Activity.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clip = android.content.ClipData.newPlainText("Best Notes", txt)
            if (android.os.Build.VERSION.SDK_INT >= 24) clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            cm.setPrimaryClip(clip); act.toast(L.t("vCopied"))
        }
        if (onDelete != null) sh.item(Icons.TRASH, L.t("del"), Sheet.RED) {
            act.confirm(L.t("vDelete"), title.text.toString(), L.t("del"), true) { closed = true; hideKb(); onDelete.invoke(); animateOut() }
        }
        sh.show()
    }

    /* ---------- guardar y cerrar ---------- */
    private fun isEmpty(): Boolean { editor.flushAll(); return title.text.isBlank() && blocksPlain(editor.blocks).isBlank() }

    /** Guarda ahora (se llama al salir y también si la bóveda se cierra sola). */
    fun saveNow() {
        if (!loaded || (!dirty && !isNew)) return
        editor.flushAll()
        if (isNew && isEmpty()) return
        val tRuns = Rich.runs(title.text)
        item.put("title", title.text.toString().trim())
        if (tRuns.any { !it.st.isPlain() }) item.put("tr", runsJson(tRuns)) else item.remove("tr")
        item.put("body", blocksJson(editor.blocks))
        item.put("note", blocksPlain(editor.blocks).trim())     // para buscar y para la vista previa
        dirty = false
        onSave(item)
    }

    fun close() {
        if (closed) return
        closed = true
        saveNow()
        hideKb()
        animateOut()
    }

    private fun animateOut() {
        view.animate().alpha(0f).translationY(dp(40).toFloat()).setDuration(220).withEndAction { (view.parent as? android.view.ViewGroup)?.removeView(view); onClosed() }.start()
    }

    private fun hideKb() {
        (act.getSystemService(Activity.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(view.windowToken, 0)
    }

    /* ---------- lo que el editor le pide a la pantalla ---------- */
    override fun onDirty() {
        if (!loaded) return
        dirty = true
        if (liveMode) return
        view.removeCallbacks(snapRun); view.postDelayed(snapRun, 700)
    }
    override fun onFocusEdit(e: RichEdit?) {
        // 🕶️ teclado en modo incógnito: lo que escribes aquí no se lo aprende el teclado
        if (e != null && android.os.Build.VERSION.SDK_INT >= 26 && (e.imeOptions and android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0) {
            e.imeOptions = e.imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            (act.getSystemService(Activity.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).restartInput(e)
        }
        view.post { paintTools() }
    }
    override fun askDone(onYes: () -> Unit) {
        act.dialog().setMessage(L.t("ckDoneQ")).setPositiveButton(L.t("ckDoneYes")) { _, _ -> onYes() }.setNegativeButton(L.t("cancel"), null).show()
    }
    override fun openMedia(file: String, mime: String) {}
    override fun noteTitle(): String = title.text.toString()
    override fun cropImage(f: FotoView) {}
    override fun rotateImage(f: FotoView) {}
    override fun drawOnImage(f: FotoView) {}
    override fun showGuides(x: Float, y: Float, snap: String, label: String?) {}
    override fun hint(msg: String) { act.toast(msg) }
    override fun onImageSelected(f: FotoView?) {}
    override fun onImageChanged(f: FotoView) {}
    override fun onChecked() {
        val items = editor.blocks.filterIsInstance<Block.ListB>().filter { it.kind == "check" }.flatMap { it.items }.filter { runsPlain(it.runs).isNotBlank() }
        if (items.size >= 2 && items.all { it.done }) Confetti.burst(act)
    }
}
