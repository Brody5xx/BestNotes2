package com.luisell.bestnotes2

import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.view.ViewGroup
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Pruebas de pantalla: importar, abrir notas y escribir (sin teléfono). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PantallaTest {
    private val ctx get() = org.robolectric.RuntimeEnvironment.getApplication()

    private fun idle() { shadowOf(Looper.getMainLooper()).idle() }
    private fun waitIo() {
        val done = java.util.concurrent.CountDownLatch(1)
        Store.io.execute { done.countDown() }
        done.await(); idle()
    }
    private fun reload() {
        var ok = false
        Store.reload { ok = true }
        var n = 0
        while (!ok && n++ < 500) { Thread.sleep(10); idle() }
        assertTrue("la lista se cargó", ok)
    }

    private fun importar(): Backup.Summary {
        val f = File(ctx.cacheDir, "r.json")
        f.writeText(javaClass.classLoader!!.getResource("respaldo.json")!!.readText())
        try { Backup.importFile(ctx, Uri.fromFile(f), "mala") {}; fail("debía fallar") } catch (_: Backup.WrongPassword) {}
        val s = Backup.importFile(ctx, Uri.fromFile(f), "prueba") {}
        reload()
        return s
    }

    private fun <T : View> find(v: View, cls: Class<T>, out: MutableList<T> = ArrayList()): MutableList<T> {
        if (cls.isInstance(v)) out.add(cls.cast(v)!!)
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), cls, out)
        return out
    }

    @Test fun planConPinesSeGuardaEnLaFoto() {
        val pins = listOf(Pins.P(0.25f, 0.5f, "cam", "Cámara 1", "IP 10.0.0.5", "fpin.jpg"), Pins.P(0.8f, 0.1f, "door", "Puerta 1"))
        val img = Block.Img("fplano.jpg", 100f, pins = Pins.json(pins))
        val back = Block.fromJson(img.toJson()) as Block.Img
        val l = Pins.parse(back.pins)
        assertEquals(2, l.size); assertEquals("Cámara 1", l[0].t); assertEquals("fpin.jpg", l[0].f); assertEquals(0.8f, l[1].x, 0.001f)
        // "Otro" con cualquier emoji
        val o = Pins.parse(Pins.json(listOf(Pins.P(0.1f, 0.1f, "pin", "Escalera", e = "🪜"))))[0]
        assertEquals("🪜", o.emoji); assertEquals("📹", l[0].emoji)
        // ✂ recortar y ⟳ girar: los pines se acomodan con la foto
        val cut = Pins.parse(Pins.crop(Pins.json(l), 0.2f, 0f, 1f, 1f))
        assertEquals(2, cut.size); assertEquals((0.25f - 0.2f) / 0.8f, cut[0].x, 0.001f)
        assertEquals(1, Pins.parse(Pins.crop(Pins.json(l), 0.5f, 0f, 1f, 1f)).size)       // el de x=0.25 quedó afuera
        val rot = Pins.parse(Pins.rotate90(Pins.json(l)))[0]
        assertEquals(0.5f, rot.x, 0.001f); assertEquals(0.25f, rot.y, 0.001f)
        // el buscador y la IA ven lo que dicen los pines
        assertTrue(blocksPlain(listOf(back)).contains("IP 10.0.0.5"))
        // la foto del pin NO se borra al limpiar (va guardada como texto con \")
        val re = Regex("\\\\?\"(?:f|wall)\\\\?\":\\\\?\"([^\"\\\\]+)")
        val found = re.findAll(blocksJson(listOf(back))).map { it.groupValues[1] }.toSet()
        assertTrue(found.contains("fplano.jpg")); assertTrue(found.contains("fpin.jpg"))
        // ↔️ la foto limpia de antes de editarla se guarda (y no se borra al limpiar)
        val ed = Block.Img("fdibujada.jpg", 80f, orig = "flimpia.jpg")
        val eb = Block.fromJson(ed.toJson()) as Block.Img
        assertEquals("flimpia.jpg", eb.orig)
        val re2 = Regex("\\\\?\"(?:f|wall|of)\\\\?\":\\\\?\"([^\"\\\\]+)")
        assertTrue(re2.findAll(blocksJson(listOf(eb))).map { it.groupValues[1] }.toSet().containsAll(setOf("fdibujada.jpg", "flimpia.jpg")))
        val k = Block.Img("a.jpg"); k.keepOrig(); k.file = "b.jpg"; k.keepOrig(); assertEquals("a.jpg", k.orig)
    }

    @Test fun pasarNotaPorQrIdaYVuelta() {
        Store.init(ctx); L.init(ctx); reload()
        val f = File(Store.mediaDir, "fqr_prueba.jpg")
        val bm = android.graphics.Bitmap.createBitmap(300, 200, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }
        f.outputStream().use { bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        val blocks = mutableListOf<Block>(Block.Text(mutableListOf(Run("Cable Cat 6 al rack"))), Block.Img("fqr_prueba.jpg", 80f, w = 300, h = 200))
        val parts = QrShare.chunks(QrShare.pack("Prueba QR", blocks))
        assertTrue(parts.size >= 1)
        val got = parts.shuffled().map { QrShare.parsePiece(it)!! }.sortedBy { it.i }
        assertEquals(parts.size, got.first().n)
        QrShare.qr(parts[0])          // el código se puede hacer
        val m = QrShare.unpack(got.joinToString("") { it.data })
        waitIo()
        assertEquals("Prueba QR", m.title)
        val back = blocksFromJson(Store.readBody(m.id).first)
        val img = back.filterIsInstance<Block.Img>().single()
        assertTrue(img.file != "fqr_prueba.jpg" && File(Store.mediaDir, img.file).exists())
        assertTrue(blocksPlain(back).contains("Cable Cat 6"))
        assertEquals(null, QrShare.parsePiece("https://example.com"))
    }

    @Test fun verEnOtroTelefonoYNotaCompleta() {
        Store.init(ctx); L.init(ctx); reload()
        // 🌐 la pagina y un video (con "Range" para adelantarlo)
        val html = File(ctx.cacheDir, "p.html").apply { writeText("<html>hola</html>") }
        val vid = File(ctx.cacheDir, "v.mp4").apply { writeBytes(ByteArray(1000) { (it % 256).toByte() }) }
        val srv = LocalShare.Server("tok123", html, mapOf("v.mp4" to vid), { null }, {})
        srv.start()
        try {
            val c = java.net.URL("http://127.0.0.1:${srv.port}/tok123/").openConnection() as java.net.HttpURLConnection
            assertEquals(200, c.responseCode); assertTrue(c.inputStream.readBytes().toString(Charsets.UTF_8).contains("hola"))
            val r = java.net.URL("http://127.0.0.1:${srv.port}/tok123/m/v.mp4").openConnection() as java.net.HttpURLConnection
            r.setRequestProperty("Range", "bytes=100-199")
            assertEquals(206, r.responseCode); val b = r.inputStream.readBytes(); assertEquals(100, b.size); assertEquals(100.toByte(), b[0])
            val bad = java.net.URL("http://127.0.0.1:${srv.port}/otra/").openConnection() as java.net.HttpURLConnection
            assertEquals(404, bad.responseCode)
        } finally { srv.stop() }
        // 📦 la nota completa en un archivo
        val f = File(Store.mediaDir, "fpack.jpg"); f.writeBytes(ByteArray(500) { 7 })
        val m = Store.createNote("Paquete", mutableListOf(Block.Text(mutableListOf(Run("Hola"))), Block.Img("fpack.jpg", 80f)))
        waitIo()
        val z = NotePack.make(ctx, m.id)!!
        assertTrue(NotePack.isPack(ctx, android.net.Uri.fromFile(z)))
        assertTrue(!NotePack.isPack(ctx, android.net.Uri.fromFile(html)))
    }

    @Test fun avisoDelViernes() {
        val c = java.util.Calendar.getInstance().apply { set(2026, java.util.Calendar.NOVEMBER, 24, 10, 0, 0) }      // martes
        val f = java.util.Calendar.getInstance().apply { timeInMillis = Weekly.nextFriday(c) }
        assertEquals(java.util.Calendar.FRIDAY, f.get(java.util.Calendar.DAY_OF_WEEK)); assertEquals(27, f.get(java.util.Calendar.DAY_OF_MONTH)); assertEquals(16, f.get(java.util.Calendar.HOUR_OF_DAY))
        c.set(2026, java.util.Calendar.NOVEMBER, 27, 17, 0, 0)      // viernes después de las 4 → el próximo
        assertEquals(4, java.util.Calendar.getInstance().apply { timeInMillis = Weekly.nextFriday(c) }.get(java.util.Calendar.DAY_OF_MONTH))
    }

    @Test fun leerEnVozAltaReconoceElIdioma() {
        org.junit.Assert.assertEquals(java.util.Locale.SIMPLIFIED_CHINESE, Speaker.langOf("请在门口等我"))
        org.junit.Assert.assertEquals(java.util.Locale.US, Speaker.langOf("Pull the cable to the rack and test the camera"))
        org.junit.Assert.assertEquals("es", Speaker.langOf("Hay que pasar el cable por el techo").language)
        org.junit.Assert.assertEquals(3, Speaker.split("Hola. Prueba uno!\nOtra línea").size)
    }

    @Test fun textoEnFotoSeMueveYGuardaSuFondo() {
        val t = Stroke("text", 0xFF3A7BFF.toInt(), 0.06f, arrayListOf(floatArrayOf(0.2f, 0.3f)), "Cable aquí").also { it.bg = 1 }
        val back = Stroke.fromJson(t.toJson())!!
        org.junit.Assert.assertEquals(1, back.bg); org.junit.Assert.assertEquals("Cable aquí", back.txt)
        val c = back.copy(); c.p[0][0] += 0.1f; c.w *= 2
        org.junit.Assert.assertEquals(0.2f, back.p[0][0], 0.0001f)       // la copia no cambia la original (para deshacer)
        org.junit.Assert.assertEquals(0.12f, c.w, 0.0001f)
    }

    @Test fun importaTodo() {
        reload(); Store.deleteForever(Store.notes.map { it.id }); waitIo()
        val s = importar()
        assertEquals(6, s.total); assertEquals(6, s.written); assertEquals(0, s.missing)
        val n1 = Store.meta("n1")!!
        assertEquals("Ticket de prueba", n1.title)
        assertEquals(0xFFFF453A.toInt(), n1.titleColor)
        assertTrue(n1.fav && n1.pinned); assertEquals("f1", n1.folder)
        assertEquals(0xFF43A047.toInt(), n1.color)
        assertNotNull(n1.thumb); assertTrue(File(Store.mediaDir, n1.thumb!!).length() > 50)
        assertEquals(1, n1.checkDone); assertEquals(2, n1.checkTotal)
        assertTrue(n1.plain.contains("cámara"))
        val (body, _) = Store.readBody("n1")
        val blocks = blocksFromJson(body)
        val img = blocks.first { it is Block.Img } as Block.Img
        assertEquals("l", img.side); assertEquals(40f, img.pct); assertEquals("14 nov 2026 · Sitio A", img.stamp)
        assertEquals("el texto de al lado de la foto", "Texto al lado", runsPlain(img.beside))
        assertTrue(Store.meta("n2")!!.hasMedia)
        assertTrue(Store.meta("n3")!!.deleted)
        assertTrue(Store.meta("n4")!!.locked)
        assertEquals("linea uno\nlinea dos", Store.meta("n6")!!.plain)
        assertTrue(Store.readBody("n5").second!!.contains("ink"))
        assertEquals("Trabajo", Store.folders.first { it.id == "f1" }.name)
        assertEquals("co7naf", Pin.saved(ctx))
        // importar otra vez no duplica nada
        val again = importar()
        assertEquals(0, again.written)
        assertEquals(6, Store.notes.size)
    }

    @Test fun pantallaPrincipalYNota() {
        importar()
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle()
        val rv = find(main.window.decorView, androidx.recyclerview.widget.RecyclerView::class.java).first()
        assertEquals(6, rv.adapter!!.itemCount)           // la tarjeta de pendientes + todas menos la de la papelera

        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n1").putExtra(NoteActivity.EXTRA_Q, "camara")).setup().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        assertTrue(ed.views.size >= 4)
        val first = ed.views[0] as TextoView
        assertTrue("búsqueda iluminada", first.edit.text.getSpans(0, first.edit.length(), SearchS::class.java).isNotEmpty())
        // escribir y poner en negrita
        first.edit.requestFocus(); first.edit.setSelection(0)
        first.edit.text.insert(0, "Hola ")
        first.edit.setSelection(0, 4)
        first.edit.applyStyle { it.copy(b = true) }
        assertTrue(Rich.runs(first.edit.text)[0].st.b)
        // convertir el renglón en checklist
        first.edit.setSelection(2)
        ed.toggleList("check")
        idle()
        assertTrue(ed.blocks[0] is Block.ListB)
        // Enter en la lista crea otro renglón
        val lv = ed.views[0] as ListaView
        val e0 = lv.edits()[0]
        e0.setSelection(4); e0.text.insert(4, "\n")
        idle()
        assertEquals(2, (ed.blocks[0] as Block.ListB).items.size)
        // guardar
        act.finish(); waitIo()
        val saved = blocksFromJson(Store.readBody("n1").first)
        assertTrue(saved[0] is Block.ListB)
        assertEquals("Hola", runsPlain((saved[0] as Block.ListB).items[0].runs))
        assertTrue((saved[0] as Block.ListB).items[0].runs[0].st.b)
    }

    @Test fun notaNuevaChecklist() {
        reload()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_NEW, "check")).setup().get()
        idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val lv = ed.views[0] as ListaView
        val e = lv.edits()[0]
        e.text.insert(0, "Comprar cable")
        e.setSelection(e.length()); e.text.insert(e.length(), "\n"); idle()
        val e2 = lv.edits().last(); e2.text.insert(0, "Switch"); idle()
        // Enter en renglón vacío termina la lista
        e2.setSelection(e2.length()); e2.text.insert(e2.length(), "\n"); idle()
        val e3 = lv.edits().last(); e3.setSelection(0); e3.text.insert(0, "\n"); idle()
        act.finish(); waitIo()
        val n = Store.notes.maxByOrNull { it.created }!!
        assertEquals("Comprar cable\nSwitch", n.plain.trim())
        assertEquals(2, n.checkTotal)
    }

    @Test fun buscarYDeshacer() {
        reload(); Store.deleteForever(Store.notes.map { it.id }); waitIo()
        importar()
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle()
        val search = find(main.window.decorView, android.widget.EditText::class.java).first()
        search.setText("CAMARA"); idle()
        val rv = find(main.window.decorView, androidx.recyclerview.widget.RecyclerView::class.java).first()
        assertEquals(1, rv.adapter!!.itemCount)
        search.setText("wifi"); idle()
        assertEquals("la nota bloqueada no se busca por dentro", 0, rv.adapter!!.itemCount)
        search.setText("#trabajo"); idle()
        assertEquals(1, rv.adapter!!.itemCount)

        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n6")).setup().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val t = ed.views[0] as TextoView
        t.edit.requestFocus(); t.edit.setSelection(t.edit.length())
        t.edit.text.insert(t.edit.length(), " extra")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        assertEquals("linea uno\nlinea dos extra", t.edit.text.toString())
        val undo = act.javaClass.getDeclaredMethod("undo").apply { isAccessible = true }
        undo.invoke(act); idle()
        val t2 = ed.views[0] as TextoView
        assertEquals("linea uno\nlinea dos", t2.edit.text.toString())
        // borrar al principio de un renglón de checklist lo vuelve texto
        ed.views[0].focusAt(0, 0); idle()
        ed.toggleList("check"); idle()
        val lv = ed.views.first { it is ListaView } as ListaView
        val e = lv.edits()[0]; e.requestFocus(); e.setSelection(0)
        e.onBackAtStart!!.invoke(e); idle()
        assertTrue(ed.blocks.none { it is Block.ListB })
        act.finish(); waitIo()
    }

    @Test fun fotos() {
        reload(); Store.deleteForever(Store.notes.map { it.id }); waitIo()
        importar()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n6")).setup().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val t = ed.views[0] as TextoView
        t.edit.requestFocus(); t.edit.setSelection(9)               // después de "linea uno"
        val name = Store.meta("n1")!!.thumb!!
        ed.insertImages(listOf(Block.Img(name, 50f, "", 25f, 0f, 40, 30, "📅 sello", 0f, 1L)))
        idle()
        assertEquals(listOf("Text", "Img", "Text"), ed.blocks.map { it.javaClass.simpleName })
        assertEquals("linea uno", runsPlain((ed.blocks[0] as Block.Text).runs))
        assertEquals("linea dos", runsPlain((ed.blocks[2] as Block.Text).runs))
        val f = ed.views[1] as FotoView
        ed.selectImage(f); idle()
        assertTrue(f.selected)
        // a un lado: aparece la caja de texto al lado
        val m = FotoView::class.java.getDeclaredMethod("setSide", String::class.java).apply { isAccessible = true }
        m.invoke(f, "l"); idle()
        assertEquals(1, f.edits().size)
        f.edits()[0].setText("al lado")
        ed.moveBlock(f, -1); idle()
        // arriba de la foto queda un renglón vacío para poder escribir encima
        assertTrue(ed.blocks[0] is Block.Text && runsPlain((ed.blocks[0] as Block.Text).runs).isEmpty())
        assertTrue(ed.blocks[1] is Block.Img)
        assertEquals("al lado", runsPlain((ed.blocks[1] as Block.Img).beside))
        // quitar la foto: el texto de al lado se queda
        ed.removeImage(ed.views.first { it is FotoView } as FotoView); idle()
        assertTrue(ed.blocks.none { it is Block.Img })
        assertTrue(blocksPlain(ed.blocks).startsWith("al lado"))
        // contorno y tamaño se guardan
        val t2 = ed.views[0] as TextoView
        t2.edit.requestFocus(); t2.edit.setSelection(0, 2)
        t2.edit.applyStyle { it.copy(o = 0xFFFF7A2A.toInt(), size = 64) }
        act.finish(); waitIo()
        val saved = blocksFromJson(Store.readBody("n6").first)
        val r0 = (saved[0] as Block.Text).runs[0]
        assertEquals(0xFFFF7A2A.toInt(), r0.st.o); assertEquals(64, r0.st.size)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun fotoDeVerdad() {
        reload()
        val png = File(ctx.cacheDir, "p.png")
        val bm = android.graphics.Bitmap.createBitmap(300, 200, android.graphics.Bitmap.Config.ARGB_8888)
        png.outputStream().use { bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val r = Photos.import(ctx, Uri.fromFile(png))
        assertNotNull("la foto se pudo poner", r)
        assertEquals(300, r!!.w); assertEquals(200, r.h)
        assertTrue(File(Store.mediaDir, r.file).length() > 0)
        val rot = Photos.rotate90(r.file)!!
        assertEquals(200, rot.w); assertEquals(300, rot.h)
        val c = Photos.crop(r.file, 0f, 0f, 0.5f, 0.5f)!!
        assertEquals(150, c.w)
    }

    @Test fun dibujoAudioYVideo() {
        reload()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_NEW, "draw")).setup().get()
        idle()
        val ink = find(act.window.decorView, InkView::class.java).first()
        assertTrue("empieza en modo dibujo", ink.drawing)
        ink.layout(0, 0, 1000, 2000)
        fun ev(a: Int, x: Float, y: Float) = android.view.MotionEvent.obtain(0, 0, a, x, y, 0).also { ink.dispatchTouchEvent(it); it.recycle() }
        ev(android.view.MotionEvent.ACTION_DOWN, 100f, 100f); ev(android.view.MotionEvent.ACTION_MOVE, 200f, 150f); ev(android.view.MotionEvent.ACTION_MOVE, 300f, 220f); ev(android.view.MotionEvent.ACTION_UP, 300f, 220f)
        assertEquals(1, ink.strokes.size)
        val ed = find(act.window.decorView, EditorView::class.java).first()
        ed.insertImages(listOf(Block.Media("audio", "noexiste.m4a", 12.0, 1000), Block.Media("video", "noexiste.mp4", 3.0, 5000)))
        idle()
        assertTrue(ed.views.any { it is MediaView }); assertTrue(ed.views.any { it is VideoCard })
        act.finish(); waitIo()
        val n = Store.notes.maxByOrNull { it.created }!!
        val ex = org.json.JSONObject(Store.readBody(n.id).second!!)
        assertEquals(1, ex.getJSONArray("ink").length())
        val back = Stroke.listFrom(ex.getJSONArray("ink"))
        assertEquals(3, back[0].p.size)
        assertTrue(n.hasMedia)
    }

    @Test fun pendientesYCompartir() {
        reload(); Store.deleteForever(Store.notes.map { it.id }); waitIo()
        importar()
        var rows: List<Pending.Row> = emptyList()
        Pending.load { rows = it }
        waitIo(); idle()
        assertEquals(listOf("Cable"), rows.map { it.text })
        Pending.markDone(rows[0]) {}
        waitIo(); idle(); waitIo()
        assertEquals(2, Store.meta("n1")!!.checkDone)
        val blocks = blocksFromJson(Store.readBody("n1").first)
        val txt = Share.text("Ticket", blocks)
        assertTrue(txt.contains("☑ Cable") && txt.contains("☑ Switch"))
        assertEquals("Ticket de prueba.pdf", Share.fileName("Ticket de prueba", "pdf"))
        // abrir la nota y compartir como imagen y PDF no se cae
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n1")).setup().get()
        waitIo(); idle()
        val page = act.javaClass.getDeclaredField("page").apply { isAccessible = true }.get(act) as android.view.View
        page.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
        page.layout(0, 0, 1080, page.measuredHeight)
        val img = Share.image(act, page, minOf(page.height, 1500), T.bg, "Ticket")
        assertTrue(img.length() > 0)          // (el PDF no se puede probar aquí: Robolectric no hace PDFs)
        // recordatorio guardado
        Reminders.add(ctx, "n1", "Cable", System.currentTimeMillis() + 3_600_000)
        assertEquals(1, Reminders.forNote(ctx, "n1").size)
        assertEquals("co7naf", Pin.hash("1234"))
    }

    @Test fun moverFotoAlLado() {
        reload(); Store.deleteForever(Store.notes.map { it.id }); waitIo()
        importar()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n6")).setup().visible().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        ed.views[0].focusAt(-1, -1)
        ed.insertImages(listOf(Block.Img(Store.meta("n1")!!.thumb!!, 40f, "", 30f, 0f, 40, 30)))
        idle()
        val f = ed.views.first { it is FotoView } as FotoView
        val root = act.window.decorView
        root.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(2200, android.view.View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1080, 2200); idle()
        val box = FotoView::class.java.getDeclaredField("box").apply { isAccessible = true }.get(f) as android.view.View
        fun ev(a: Int, x: Float, y: Float) = android.view.MotionEvent.obtain(0, 0, a, x, y, 0).also { box.dispatchTouchEvent(it); it.recycle() }
        ev(android.view.MotionEvent.ACTION_DOWN, 50f, 50f); ev(android.view.MotionEvent.ACTION_UP, 50f, 50f); idle()
        assertTrue("se selecciona", f.selected)
        ev(android.view.MotionEvent.ACTION_DOWN, 50f, 50f)
        ev(android.view.MotionEvent.ACTION_MOVE, -200f, 52f); ev(android.view.MotionEvent.ACTION_MOVE, -900f, 55f)
        ev(android.view.MotionEvent.ACTION_UP, -900f, 55f); idle()
        assertEquals("pegada a la izquierda = texto al lado", "l", f.block.side)
        assertEquals(1, f.edits().size)
        act.finish(); waitIo()
    }

    @Test fun bovedaDeBestNotes() {
        val v = org.json.JSONObject(javaClass.classLoader!!.getResource("boveda.json")!!.readText())
        val files = HashMap<String, String>()
        val fo = v.getJSONObject("files"); fo.keys().forEach { files[it] = fo.getString(it) }
        VaultBox.wipe(ctx)
        assertEquals("ok", VaultBox.importRaw(ctx, files))
        try { VaultBox.open(ctx, "otra"); fail("debía fallar") } catch (_: VaultBox.WrongPass) {}
        val k = VaultBox.open(ctx, v.getString("pass"))
        val list = VaultBox.loadIndex(ctx, k)
        assertEquals("Secreta-123", list.getJSONObject(0).getString("pass"))
        val out = File(ctx.cacheDir, "x.txt")
        VaultBox.unsealStream(ctx, "f_abc.bin", k, out)
        assertEquals("hola archivo", out.readText())
        // guardar algo nuevo y volverlo a leer
        VaultBox.sealStream(ctx, "f_new.bin", k, "contenido grande".byteInputStream())
        VaultBox.unsealStream(ctx, "f_new.bin", k, out)
        assertEquals("contenido grande", out.readText())
        // cambiar la contraseña
        list.getJSONObject(0).put("file", org.json.JSONObject().put("name", "a.txt"))
        val k2 = VaultBox.changePass(ctx, k, "nueva123", list)
        VaultBox.open(ctx, "nueva123")
        VaultBox.unsealStream(ctx, "f_abc.bin", k2, out)
        assertEquals("hola archivo", out.readText())
        // la calculadora y la bóveda abren sin errores
        Robolectric.buildActivity(CalcActivity::class.java).setup()
        Robolectric.buildActivity(VaultActivity::class.java).setup()
    }

    @Test fun colorDelTituloSeGuarda() {
        importar()
        var act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n1")).setup().get()
        waitIo(); idle()
        val t = NoteActivity::class.java.getDeclaredField("title").apply { isAccessible = true }.get(act) as TitleEdit
        t.requestFocus(); t.setSelection(0, 3)
        val style = NoteActivity::class.java.getDeclaredMethod("style", Boolean::class.java, Function1::class.java).apply { isAccessible = true }
        style.invoke(act, false, { s: St -> s.copy(color = 0xFF30D158.toInt()) })
        t.setSelection(3, 6)
        style.invoke(act, false, { s: St -> s.copy(color = 0xFFBF5AF2.toInt(), o = 0xFFFF375F.toInt()) })
        act.finish(); idle(); waitIo()
        // al volver a entrar, los colores siguen
        act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n1")).setup().get()
        waitIo(); idle()
        val t2 = NoteActivity::class.java.getDeclaredField("title").apply { isAccessible = true }.get(act) as TitleEdit
        val runs = Rich.runs(t2.text)
        assertEquals(0xFF30D158.toInt(), runs[0].st.color)
        assertTrue(runs.any { it.st.color == 0xFFBF5AF2.toInt() && it.st.o == 0xFFFF375F.toInt() })
        // y la tarjeta de inicio también
        assertTrue(Store.meta("n1")!!.pv!!.contains("\"t\""))
    }

    @Test fun quitarColoresSeGuarda() {
        importar()
        fun open(): NoteActivity { val a = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n1")).setup().get(); waitIo(); idle(); return a }
        fun edits(a: NoteActivity) = find(a.window.decorView, RichEdit::class.java).filter { it !is TitleEdit && it.text.isNotEmpty() }
        val style = NoteActivity::class.java.getDeclaredMethod("style", Boolean::class.java, Function1::class.java).apply { isAccessible = true }
        var act = open()
        val e = edits(act).first()
        e.requestFocus(); e.setSelection(0, e.text.length)
        style.invoke(act, false, { s: St -> s.copy(color = 0xFF0A84FF.toInt(), bg = 0xFF690AFF.toInt(), o = 0xFF0A84FF.toInt()) })
        act.finish(); idle(); waitIo()
        act = open()
        assertTrue("se guardó el color", Rich.runs(edits(act).first().text).any { it.st.color != 0 })
        // ahora se quitan con la selección de varias líneas (Seleccionar todo)
        val ms = NoteActivity::class.java.getDeclaredMethod("multiStart", RichEdit::class.java, Boolean::class.java, Int::class.java, Int::class.java, Boolean::class.java).apply { isAccessible = true }
        ms.invoke(act, null, true, -1, -1, false); idle()
        style.invoke(act, false, { s: St -> s.copy(color = 0) }); idle()
        style.invoke(act, false, { s: St -> s.copy(bg = 0) }); idle()
        style.invoke(act, false, { s: St -> s.copy(o = 0) }); idle()
        act.finish(); idle(); waitIo()
        act = open()
        val runs = edits(act).flatMap { Rich.runs(it.text) }
        // y si después de quitarlos sigues escribiendo al final, lo nuevo sale sin color y todo se queda así
        val me = NoteActivity::class.java.getDeclaredMethod("multiEnd").apply { isAccessible = true }
        ms.invoke(act, null, true, -1, -1, false); idle()
        style.invoke(act, false, { s: St -> s.copy(color = 0) }); idle()
        me.invoke(act); idle()
        val e2 = edits(act).last()
        e2.requestFocus(); e2.setSelection(e2.text.length)
        e2.text.insert(e2.text.length, "\nJdjd"); idle()
        val vis = edits(act).flatMap { Rich.runs(it.text) }
        assertTrue("en pantalla sin color: " + vis.filter { it.st.color != 0 || it.st.bg != 0 || it.st.o != 0 }.map { it.text }, vis.none { it.st.color != 0 || it.st.bg != 0 || it.st.o != 0 })
        act.finish(); idle(); waitIo()
        act = open()
        val r3 = edits(act).flatMap { Rich.runs(it.text) }
        assertTrue("guardado con lo nuevo", r3.any { it.text.contains("Jdjd") })
        assertTrue("sigue sin color: " + r3.filter { it.st.color != 0 || it.st.bg != 0 || it.st.o != 0 }.map { it.text }, r3.none { it.st.color != 0 || it.st.bg != 0 || it.st.o != 0 })
        assertTrue("los colores se quitaron: " + runs.filter { it.st.color != 0 || it.st.bg != 0 || it.st.o != 0 }.map { it.text }, runs.none { it.st.color != 0 || it.st.bg != 0 || it.st.o != 0 })
    }

    @Test fun quitarColoresComoEnElVideo() {
        importar()
        fun open(): NoteActivity { val a = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n1")).setup().get(); waitIo(); idle(); return a }
        fun edits(a: NoteActivity) = find(a.window.decorView, RichEdit::class.java).filter { it !is TitleEdit && it.text.isNotEmpty() }
        val style = NoteActivity::class.java.getDeclaredMethod("style", Boolean::class.java, Function1::class.java).apply { isAccessible = true }
        val ms = NoteActivity::class.java.getDeclaredMethod("multiStart", RichEdit::class.java, Boolean::class.java, Int::class.java, Int::class.java, Boolean::class.java).apply { isAccessible = true }
        val me = NoteActivity::class.java.getDeclaredMethod("multiEnd").apply { isAccessible = true }
        val bad = { r: Run -> r.st.color != 0 || r.st.bg != 0 || r.st.o != 0 }
        var act = open()
        var e = edits(act).first()
        val pink = St(color = 0xFF0A84FF.toInt(), bg = 0x73690AFF, o = 0xFF0A84FF.toInt(), b = true)
        e.requestFocus(); e.setText(Rich.build(listOf(Run("Jdkd\n\nNdnd\n\nJdjdkd\nJdkd\n", pink))), android.widget.TextView.BufferType.EDITABLE); idle()
        act.finish(); idle(); waitIo()
        act = open(); e = edits(act).first()
        val a = e.text.indexOf("Ndnd"); val b = e.text.lastIndexOf("Jdkd") + 4
        ms.invoke(act, e, false, a, b, false); idle()
        style.invoke(act, false, { s: St -> s.copy(bg = 0) }); idle()
        style.invoke(act, false, { s: St -> s.copy(o = 0) }); idle()
        style.invoke(act, false, { s: St -> s.copy(color = 0) }); idle()
        me.invoke(act); idle()
        e.requestFocus(); e.setSelection(e.text.length)
        e.text.insert(e.text.length, "Jdjd"); idle()
        act.finish(); idle(); waitIo()
        act = open(); e = edits(act).first()
        val after = Rich.runs(e.text)
        assertEquals("al volver a entrar queda igual que en pantalla", listOf("Jdkd\n\n", "Ndnd\n\nJdjdkd\nJdkd\nJdjd"), after.map { it.text })
        assertEquals(listOf(true, false), after.map(bad))
    }

    @Test fun quitarEstiloAPalabrasMezcladas() {
        importar()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n1")).setup().get(); waitIo(); idle()
        val e = find(act.window.decorView, RichEdit::class.java).filter { it !is TitleEdit && it.text.isNotEmpty() }.first()
        @Suppress("UNCHECKED_CAST") val btn = (NoteActivity::class.java.getDeclaredField("toolBtns").apply { isAccessible = true }.get(act) as HashMap<String, View>)
        val ms = NoteActivity::class.java.getDeclaredMethod("multiStart", RichEdit::class.java, Boolean::class.java, Int::class.java, Int::class.java, Boolean::class.java).apply { isAccessible = true }
        val me = NoteActivity::class.java.getDeclaredMethod("multiEnd").apply { isAccessible = true }
        val it = St(i = true, u = true)
        e.requestFocus(); e.setText(Rich.build(listOf(Run("uno "), Run("dos tres", it), Run(" cuatro"))), android.widget.TextView.BufferType.EDITABLE); idle()
        fun word(w: String) = Rich.runs(e.text).let { rs -> var i = 0; var st = St.PLAIN; val at = e.text.indexOf(w); for (r in rs) { if (at >= i && at < i + r.text.length) st = r.st; i += r.text.length }; st }
        // 1) con la selección del teléfono: una palabra modificada (antes miraba la letra de ANTES y no se quitaba)
        RichEdit.onUserSelect = null       // (en la prueba el reloj empieza en 0 y parecería un dedo)
        val a = e.text.indexOf("dos"); e.setSelection(a, a + 3); idle()
        btn["i"]!!.performClick(); idle(); btn["u"]!!.performClick(); idle()
        assertEquals("se quitó la cursiva y el subrayado", St.PLAIN, word("dos"))
        assertEquals("tres no se tocó", it, word("tres"))
        // 2) con la selección de la app: "tres cuatro" (una modificada y una normal) → primer toque a todas, segundo se quita a todas
        val b = e.text.indexOf("tres")
        ms.invoke(act, e, false, b, e.text.length, false); idle()
        btn["u"]!!.performClick(); idle()
        assertTrue(word("tres").u && word("cuatro").u)
        btn["u"]!!.performClick(); idle()
        assertTrue(!word("tres").u && !word("cuatro").u)
        btn["i"]!!.performClick(); idle()
        assertTrue(word("tres").i && word("cuatro").i)
        btn["i"]!!.performClick(); idle()
        assertEquals(St.PLAIN, word("cuatro")); assertEquals(St.PLAIN, word("tres"))
        me.invoke(act); idle()
        assertEquals("uno no se tocó", St.PLAIN, word("uno"))
    }

    @Test fun dosToquesSeleccionaUnaPalabra() {
        importar()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n1")).setup().get(); waitIo(); idle()
        val e = find(act.window.decorView, RichEdit::class.java).filter { it !is TitleEdit && it.text.isNotEmpty() }.first()
        e.setText(Rich.build(listOf(Run("uno, dos, tres, cuatro"))), android.widget.TextView.BufferType.EDITABLE); idle()
        val lay = e.layout!!
        val at = e.text.indexOf("dos") + 1
        val x = lay.getPrimaryHorizontal(at) + e.totalPaddingLeft; val y = (lay.getLineTop(0) + lay.getLineBottom(0)) / 2f + e.totalPaddingTop
        fun ev(a: Int, t: Long) = MotionEvent.obtain(1000, t, a, x, y, 0)
        e.dispatchTouchEvent(ev(MotionEvent.ACTION_DOWN, 1000)); e.dispatchTouchEvent(ev(MotionEvent.ACTION_UP, 1060))
        e.dispatchTouchEvent(ev(MotionEvent.ACTION_DOWN, 1180)); e.dispatchTouchEvent(ev(MotionEvent.ACTION_UP, 1240)); idle()
        @Suppress("UNCHECKED_CAST")
        val pcs = NoteActivity::class.java.getDeclaredMethod("mPieces").apply { isAccessible = true }.invoke(act) as List<Triple<EditText, Int, Int>>
        // (en la prueba las letras no tienen el ancho real: se mira qué palabra quedó bajo el dedo)
        val off = e.getOffsetForPosition(x, y)
        val want = Regex("[\\p{L}]+").findAll(e.text).first { off in it.range.first..it.range.last + 1 }.value
        assertEquals("solo la palabra, sin la coma", listOf(want), pcs.map { (ed, a, b) -> ed.text.substring(a, b) })
    }

    @Test fun tresToquesYDeshacerFino() {
        importar()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, "n1")).setup().get(); waitIo(); idle()
        val e = find(act.window.decorView, RichEdit::class.java).filter { it !is TitleEdit && it.text.isNotEmpty() }.first()
        e.setText(Rich.build(listOf(Run("primera linea\n  segunda linea aqui  \ntercera"))), android.widget.TextView.BufferType.EDITABLE); idle()
        val lay = e.layout!!
        // un toque en "segunda" (renglón 2)
        val line = lay.getLineForOffset(e.text.indexOf("segunda") + 2)
        val x = lay.getPrimaryHorizontal(e.text.indexOf("segunda") + 2) + e.totalPaddingLeft
        val y = (lay.getLineTop(line) + lay.getLineBottom(line)) / 2f + e.totalPaddingTop
        fun ev(a: Int, t: Long) = MotionEvent.obtain(1000, t, a, x, y, 0)
        var t0 = 5000L
        repeat(3) { e.dispatchTouchEvent(ev(MotionEvent.ACTION_DOWN, t0)); e.dispatchTouchEvent(ev(MotionEvent.ACTION_UP, t0 + 50)); t0 += 150 }
        idle()
        @Suppress("UNCHECKED_CAST")
        fun pcs() = (NoteActivity::class.java.getDeclaredMethod("mPieces").apply { isAccessible = true }.invoke(act) as List<Triple<EditText, Int, Int>>).map { (ed, a, b) -> ed.text.substring(a, b) }
        val off = e.getOffsetForPosition(x, y)
        val t = e.text.toString()
        val want = t.substring(t.lastIndexOf('\n', off - 1) + 1, t.indexOf('\n', off).let { if (it < 0) t.length else it }).trim()
        assertEquals("tres toques = el renglón (sin espacios de las puntas)", listOf(want), pcs())
        // ↩️ cada estilo es un paso de deshacer
        @Suppress("UNCHECKED_CAST") val btn = (NoteActivity::class.java.getDeclaredField("toolBtns").apply { isAccessible = true }.get(act) as HashMap<String, View>)
        btn["b"]!!.performClick(); idle()
        btn["i"]!!.performClick(); idle()
        val w = want.split(" ").first()
        fun st(): St { val at = e.text.indexOf(w); var i = 0; for (r in Rich.runs(e.text)) { if (at >= i && at < i + r.text.length) return r.st; i += r.text.length }; return St.PLAIN }
        assertTrue(st().b && st().i)
        NoteActivity::class.java.getDeclaredMethod("undo").apply { isAccessible = true }.invoke(act); idle()
        val e2 = find(act.window.decorView, RichEdit::class.java).filter { it !is TitleEdit && it.text.contains(w) }.first()
        val st2 = Rich.runs(e2.text).let { rs -> val at = e2.text.indexOf(w); var i = 0; var r0 = St.PLAIN; for (r in rs) { if (at >= i && at < i + r.text.length) r0 = r.st; i += r.text.length }; r0 }
        assertTrue("deshacer quitó SOLO la cursiva", st2.b && !st2.i)
    }

    @Test fun notaSecretaComoNotaNormal() {
        VaultBox.wipe(ctx)
        val k = VaultBox.create(ctx, "clave123")
        val act = Robolectric.buildActivity(VaultActivity::class.java).setup().get()
        VaultActivity::class.java.getDeclaredField("keys").apply { isAccessible = true }.set(act, k)
        VaultActivity::class.java.getDeclaredMethod("showOpen").apply { isAccessible = true }.invoke(act); idle()
        val open = VaultActivity::class.java.getDeclaredMethod("openNote", org.json.JSONObject::class.java).apply { isAccessible = true }
        open.invoke(act, org.json.JSONObject().put("type", "note")); idle()
        val title = find(act.window.decorView, TitleEdit::class.java).first()
        title.setText("Mi secreto")
        val body = find(act.window.decorView, RichEdit::class.java).first { it !is TitleEdit }
        body.setText(Rich.build(listOf(Run("Código ", St(b = true, color = 0xFF30D158.toInt())), Run("1234"))), android.widget.TextView.BufferType.EDITABLE)
        body.onEdit?.invoke(); idle()
        val ed = VaultActivity::class.java.getDeclaredField("noteEd").apply { isAccessible = true }.get(act) as VaultNote
        ed.close(); idle(); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        val items = VaultActivity::class.java.getDeclaredField("items").apply { isAccessible = true }.get(act) as org.json.JSONArray
        assertEquals(1, items.length())
        val it = items.getJSONObject(0)
        assertEquals("Mi secreto", it.optString("title"))
        assertEquals("Código 1234", it.optString("note"))
        // se guardó cifrado (el índice de la bóveda no tiene el texto a la vista)
        Thread.sleep(300)
        assertFalse(String(VaultBox.file(ctx, "index.bin").readBytes(), Charsets.ISO_8859_1).contains("1234"))
        // al volver a abrirla, los estilos siguen ahí
        open.invoke(act, it); idle()
        val body2 = find(act.window.decorView, RichEdit::class.java).first { it !is TitleEdit && it.text.isNotEmpty() }
        val r = Rich.runs(body2.text)
        assertTrue("negrita y verde se guardaron", r.first().st.b && r.first().st.color == 0xFF30D158.toInt())
        VaultBox.wipe(ctx)
    }

    @Test fun respaldoIdaYVuelta() {
        importar()
        val n1 = Store.meta("n1")!!
        val (body0, _) = Store.readBody("n1")
        val foto = Regex("\"f\":\"([^\"]+)\"").find(body0!!)!!.groupValues[1]
        File(ctx.filesDir, "historial").mkdirs(); File(ctx.filesDir, "historial/n1.json").writeText("[]")
        val out = File(ctx.cacheDir, "bk.json")
        Backup.exportFile(ctx, "secreta1", out) {}
        assertTrue(out.length() > 100)
        // se borra la nota y su foto, y se vuelve a traer del respaldo
        Store.deleteForever(listOf("n1")); waitIo()
        File(Store.mediaDir, foto).delete()
        reload()
        assertEquals(null, Store.meta("n1"))
        try { Backup.importFile(ctx, Uri.fromFile(out), "otra") {}; fail("debía fallar") } catch (_: Backup.WrongPassword) {}
        Backup.importFile(ctx, Uri.fromFile(out), "secreta1") {}
        reload()
        val back = Store.meta("n1")!!
        assertEquals(n1.title, back.title)
        assertEquals(body0, Store.readBody("n1").first)
        assertTrue("la foto volvió", File(Store.mediaDir, foto).length() > 0)
    }

    @Test fun compartirVariasNotas() {
        importar()
        val items = Export.load(Store.notes.map { it.id })
        assertTrue("las de PIN no se mandan", items.none { it.meta.locked })
        val page = File(ctx.cacheDir, "p.html")
        Export.page(ctx, items, page)
        val html = page.readText()
        assertTrue(html.contains("src=\"data:image"))
        assertTrue(html.contains("<audio") || html.contains("<video"))
        assertTrue(html.contains("Ticket"))
        assertTrue(Export.text(items).contains("☐"))
    }

    /** El destello (las líneas blancas) se mueve junto con la foto. */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun destelloSigueALaFoto() {
        val g = GlowBorder(3f, 12f)
        fun whiteBox(l: Int, t: Int): android.graphics.Rect {
            g.setBounds(l, t, l + 300, t + 400)
            val bm = android.graphics.Bitmap.createBitmap(1200, 1200, android.graphics.Bitmap.Config.ARGB_8888)
            g.draw(android.graphics.Canvas(bm))
            var x0 = 9999; var y0 = 9999; var x1 = -1; var y1 = -1
            for (y in 0 until 1200 step 2) for (x in 0 until 1200 step 2) { val c = bm.getPixel(x, y); if ((c ushr 24) > 200 && (c and 0xFF) > 230 && (c shr 16 and 0xFF) > 230) { x0 = minOf(x0, x); y0 = minOf(y0, y); x1 = maxOf(x1, x); y1 = maxOf(y1, y) } }
            return android.graphics.Rect(x0, y0, x1, y1)
        }
        val a = whiteBox(50, 50)
        val b = whiteBox(700, 600)          // la misma foto, movida
        org.junit.Assert.assertTrue("debe haber líneas blancas", a.right > 0)
        org.junit.Assert.assertTrue("las líneas blancas deben estar dentro de la foto movida: $b", b.left >= 700 && b.top >= 600 && b.right <= 1000 && b.bottom <= 1000)
    }

    /** La perilla flota afuera de la foto (encima del texto): igual tiene que responder cada vez que la tocas. */
    @Test fun perillaRespondeAunqueEsteEncimaDelTexto() {
        reload()
        val bm = android.graphics.Bitmap.createBitmap(60, 40, android.graphics.Bitmap.Config.ARGB_8888)
        val r = Photos.saveNew(bm)
        val m = Store.createNote("Perilla", mutableListOf(Block.Text(mutableListOf(Run("Hola mundo"))), Block.Img(r.file, 50f, "", 0f, 0f, 60, 40)))
        waitIo(); idle()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, m.id)).setup().visible().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val f = ed.views.first { it is FotoView } as FotoView
        f.setSelected(true); idle()
        val k = ed.knobView!!
        val img = ed.blocks.first { it is Block.Img } as Block.Img
        repeat(2) { vez ->
            val l = IntArray(2); k.getLocationOnScreen(l)
            val x = l[0] + k.width / 2f; val y = l[1] + k.height / 2f
            fun ev(a: Int, dx: Float, dy: Float) = MotionEvent.obtain(0, 0, a, x + dx, y + dy, 0)     // en la prueba rawX = x
            val before = img.rot
            // el toque llega al editor (el padre), no a la perilla: el editor se lo pasa
            ed.dispatchTouchEvent(ev(MotionEvent.ACTION_DOWN, 0f, 0f))
            ed.dispatchTouchEvent(ev(MotionEvent.ACTION_MOVE, -80f, 120f))
            ed.dispatchTouchEvent(ev(MotionEvent.ACTION_UP, -80f, 120f))
            idle()
            org.junit.Assert.assertNotEquals("vez ${vez + 1}: la perilla debe girar la foto", before, img.rot)
        }
    }

    /** ⇔ Estirar a lo ancho: al llegar a la orilla de la otra foto se pega (quedan parejitas). Abajo: cambia el alto. */
    @Test fun estirarFotoSePegaALaOtra() {
        reload()
        val bm = android.graphics.Bitmap.createBitmap(60, 40, android.graphics.Bitmap.Config.ARGB_8888)
        val r1 = Photos.saveNew(bm); val r2 = Photos.saveNew(bm)
        val m = Store.createNote("Estirar", mutableListOf(Block.Text(mutableListOf(Run("Hola"))),
            Block.Img(r1.file, 60f, "", 25f, 0f, 60, 40), Block.Text(mutableListOf(Run("Medio"))), Block.Img(r2.file, 40f, "", 0f, 0f, 60, 40)))
        waitIo(); idle()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, m.id)).setup().visible().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val fs = ed.views.filterIsInstance<FotoView>()
        val f = fs[1]
        ed.selectImage(f); idle()
        fun drag(dot: View, dx: Float, dy: Float, up: Boolean = true) {
            val l = IntArray(2); dot.getLocationOnScreen(l)
            val x = l[0] + dot.width / 2f; val y = l[1] + dot.height / 2f
            ed.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0))
            ed.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, x + dx / 2, y + dy / 2, 0))
            ed.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, x + dx, y + dy, 0))
            if (up) ed.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, x + dx, y + dy, 0))
            idle()
        }
        val right = f.dots[1]
        org.junit.Assert.assertEquals(View.VISIBLE, right.visibility)
        val W = ed.width - ed.paddingLeft - ed.paddingRight
        // casi hasta la orilla de la de arriba (le faltan 5 px): se pega exacto
        drag(right, W * 0.2f - 5f, 0f)
        assertEquals(60f, f.block.pct, 0.6f)
        org.junit.Assert.assertTrue("ahora tiene forma propia", f.block.ar > 0f)
        assertEquals("mismo ancho que la de arriba", fs[0].edgesOnScreen()!!.width(), f.edgesOnScreen()!!.width(), 2f)
        // abajo: más alta
        val ar0 = f.block.ar
        drag(f.dots[2], 0f, 150f)
        org.junit.Assert.assertTrue("más alta: ${f.block.ar} > $ar0", f.block.ar > ar0 + 0.05f)
        // se guarda
        assertEquals(f.block.ar, (Block.fromJson(f.block.toJson()) as Block.Img).ar, 0.001f)
    }

    /** 👔 La IA solo cambia las letras: las fotos y las listas se quedan en su lugar. */
    @Test fun iaSoloCambiaLasLetras() {
        reload()
        val bm = android.graphics.Bitmap.createBitmap(60, 40, android.graphics.Bitmap.Config.ARGB_8888)
        val r = Photos.saveNew(bm)
        val li = Block.ListB("ol", mutableListOf(Item(mutableListOf(Run("dos cables")))))
        val m = Store.createNote("Casa", mutableListOf(Block.Text(mutableListOf(Run("hola amigo\nfoto abajo"))), Block.Img(r.file, 50f, "", 25f, 0f, 60, 40), li))
        waitIo(); idle()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, m.id)).setup().visible().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val f = NoteActivity::class.java.getDeclaredMethod("applyPieces", Map::class.java).apply { isAccessible = true }
        f.invoke(act, mapOf(0 to "Hola, estimado", 1 to "La foto está abajo", 3 to "Dos cables"))
        idle()
        val bl = ed.blocks.filter { !(it is Block.Text && runsPlain(it.runs).isBlank()) }
        assertEquals("Hola, estimado\nLa foto está abajo", runsPlain((bl[0] as Block.Text).runs))
        org.junit.Assert.assertTrue("la foto sigue en su lugar", bl[1] is Block.Img && (bl[1] as Block.Img).file == r.file)
        assertEquals("Dos cables", runsPlain((bl[2] as Block.ListB).items[0].runs))
    }

    /** 🎬 El video se mueve como las fotos: lo dejas presionado, lo llevas a la orilla y el texto va al lado. */
    @Test fun videoSeMueveYTextoAlLado() {
        reload()
        val m = Store.createNote("Video", mutableListOf(Block.Text(mutableListOf(Run("Hola"))), Block.Media("video", "noexiste.mp4", pct = 50f, x = 25f)))
        waitIo(); idle()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, m.id)).setup().visible().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val vc = ed.views.first { it is VideoCard } as VideoCard
        val frame = find(vc.view, android.widget.FrameLayout::class.java).first { it.width > 0 && it.childCount >= 2 }
        val l = IntArray(2); frame.getLocationOnScreen(l)
        val x = l[0] + frame.width / 2f; val y = l[1] + frame.height / 2f
        frame.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0))
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        frame.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, x - 2000f, y, 0))
        frame.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, x - 2000f, y, 0))
        idle()
        assertEquals("a la orilla izquierda: texto a la derecha", "l", vc.block.side)
        val back = Block.fromJson(vc.block.toJson()) as Block.Media
        assertEquals("l", back.side); assertEquals(50f, back.pct, 0.01f)
        org.junit.Assert.assertTrue("quedó escogido (brillo y bolitas)", ed.selVideo === vc)
        // 🔵 la bolita de la derecha lo agranda
        val dot = vc.dots[1]; dot.getLocationOnScreen(l)
        val dx = l[0] + dot.width / 2f; val dy = l[1] + dot.height / 2f
        ed.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, dx, dy, 0))
        ed.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, dx + 150f, dy, 0))
        ed.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, dx + 150f, dy, 0))
        idle()
        org.junit.Assert.assertTrue("más grande: ${vc.block.pct}", vc.block.pct > 55f)
        ed.selectImage(null); idle()
        org.junit.Assert.assertTrue(ed.selVideo == null)
    }

    /** Bajaste la foto: tocando el espacio de arriba escribes JUSTO arriba de la foto. */
    @Test fun escribirJustoArribaDeLaFoto() {
        reload()
        val bm = android.graphics.Bitmap.createBitmap(60, 40, android.graphics.Bitmap.Config.ARGB_8888)
        val r = Photos.saveNew(bm)
        val m = Store.createNote("Arriba", mutableListOf(Block.Text(mutableListOf(Run("Hola"))), Block.Img(r.file, 50f, "", 25f, 120f, 60, 40)))
        waitIo(); idle()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, m.id)).setup().visible().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val f = ed.views.first { it is FotoView } as FotoView
        val d = ctx.resources.displayMetrics.density
        ed.writeInGap(f, 120 * d - 5)              // tocar justo arriba de la foto
        idle()
        assertEquals(0f, (ed.blocks.first { it is Block.Img } as Block.Img).y)
        val t = ed.views[0] as TextoView
        assertTrue("el texto debe tener el cursor", t.edit.hasFocus())
        t.edit.text.insert(t.edit.selectionStart, "X")
        val txt = t.edit.text.toString()
        assertTrue("la X debe quedar en el último renglón, justo arriba de la foto: «$txt»", txt.endsWith("X"))
        assertTrue("debe haber renglones vacíos entre Hola y la X: «$txt»", txt.startsWith("Hola\n\n"))
    }

    /** ↕ Seleccionar TODA la nota (título + renglones de la lista) y ponerle negrita a todo junto. */
    @Test fun seleccionarVariasLineas() {
        reload()
        val m = Store.createNote("Casa", mutableListOf(Block.Text(mutableListOf(Run("Preguntas:"))),
            Block.ListB("ol", mutableListOf(Item(mutableListOf(Run("uno"))), Item(mutableListOf(Run("dos"))), Item(mutableListOf(Run("tres")))))))
        waitIo(); idle()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, m.id)).setup().visible().get()
        waitIo(); idle()
        val start = NoteActivity::class.java.getDeclaredMethod("multiStart", RichEdit::class.java, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        start.invoke(act, null, true, -1, -1, false); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(800))
        @Suppress("UNCHECKED_CAST")
        val pieces = NoteActivity::class.java.getDeclaredMethod("mPieces").apply { isAccessible = true }.invoke(act) as List<Triple<android.widget.EditText, Int, Int>>
        assertEquals("título + 1 texto + 3 renglones", 5, pieces.size)
        val sty = NoteActivity::class.java.getDeclaredMethod("multiStyle", Function1::class.java, Boolean::class.java).apply { isAccessible = true }
        sty.invoke(act, { s: St -> s.copy(b = !s.b) }, false); idle()
        NoteActivity::class.java.getDeclaredMethod("multiEnd").apply { isAccessible = true }.invoke(act); idle()
        act.finish(); waitIo()
        val saved = blocksFromJson(Store.readBody(m.id).first)
        val items = (saved.first { it is Block.ListB } as Block.ListB).items
        assertTrue("todos los renglones en negrita", items.all { it.runs.all { r -> r.st.b } })
        assertTrue((saved.first { it is Block.Text } as Block.Text).runs.all { it.st.b })
    }

    /** ☰ Líneas sueltas: renglón 1 sí, 2 no, 3 sí → se copian juntos. Y de corrido de un renglón a otro. */
    @Test fun lineasSueltasYDeCorrido() {
        reload()
        val m = Store.createNote("Lista", mutableListOf(Block.ListB("ul", mutableListOf(Item(mutableListOf(Run("línea 1"))), Item(mutableListOf(Run("línea 2"))), Item(mutableListOf(Run("línea 3")))))))
        waitIo(); idle()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, m.id)).setup().visible().get()
        waitIo(); idle()
        val c = NoteActivity::class.java
        fun f(n: String) = c.getDeclaredField(n).apply { isAccessible = true }
        c.getDeclaredMethod("multiStart", RichEdit::class.java, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(act, null, true, -1, -1, false)
        idle()
        @Suppress("UNCHECKED_CAST") val edits = f("mEdits").get(act) as List<android.widget.EditText>
        // edits: título, línea 1, línea 2, línea 3
        f("mLinesMode").setBoolean(act, true)
        val tog = c.getDeclaredMethod("toggleLine", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).apply { isAccessible = true }
        (f("mRanges").get(act) as ArrayList<*>).clear(); tog.invoke(act, 1, 2); tog.invoke(act, 3, 2)
        c.getDeclaredMethod("multiCopy").apply { isAccessible = true }.invoke(act)
        val clip = (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip!!.getItemAt(0).text.toString()
        assertEquals("línea 1\nlínea 3", clip)
        // de corrido: desde la mitad de la línea 1 hasta la mitad de la línea 3
        f("mLinesMode").setBoolean(act, false)
        f("mA").set(act, 1 to 3); f("mB").set(act, 3 to 5)
        c.getDeclaredMethod("multiCopy").apply { isAccessible = true }.invoke(act)
        val clip2 = (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip!!.getItemAt(0).text.toString()
        assertEquals("ea 1\nlínea 2\nlínea", clip2)
        assertTrue(edits.size >= 4)
    }

    /** Dejar presionada una palabra y SOLTAR el dedo: la selección NO se quita. Un toque nuevo sí la quita. */
    @Test fun soltarElDedoNoQuitaLaSeleccion() {
        reload()
        val m = Store.createNote("Lista", mutableListOf(Block.ListB("ol", mutableListOf(Item(mutableListOf(Run("Two glass break wires"))), Item(mutableListOf(Run("Two cables")))))))
        waitIo(); idle()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, m.id)).setup().visible().get()
        waitIo(); idle()
        val c = NoteActivity::class.java
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val e = (ed.views.first { it is ListaView }).edits()[0]
        e.requestFocus()
        c.getDeclaredMethod("startFromNative", RichEdit::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(act, e, 4, 9)
        idle()
        val multi = c.getDeclaredField("multi").apply { isAccessible = true }
        assertTrue(multi.get(act) != null)
        // el MISMO dedo se mueve un poquito y se suelta (llega sin ACTION_DOWN)
        val tl = View::class.java.getDeclaredMethod("getListenerInfo").apply { isAccessible = true }.invoke(e).let { li -> li.javaClass.getDeclaredField("mOnTouchListener").apply { isAccessible = true }.get(li) as View.OnTouchListener }
        fun ev(a: Int) = android.view.MotionEvent.obtain(0, 0, a, 10f, 10f, 0)
        tl.onTouch(e, ev(android.view.MotionEvent.ACTION_MOVE)); tl.onTouch(e, ev(android.view.MotionEvent.ACTION_UP)); idle()
        assertTrue("soltar el dedo no debe quitar la selección", multi.get(act) != null)
        // un toque nuevo (DOWN + UP) sí la quita
        tl.onTouch(e, ev(android.view.MotionEvent.ACTION_DOWN)); tl.onTouch(e, ev(android.view.MotionEvent.ACTION_UP)); idle()
        assertTrue(multi.get(act) == null)
    }

    /** ⚓ "Anclar igual": la foto nueva toma el tamaño y lugar de la foto anclada de arriba. */
    @Test fun anclarIgualQueLaAnterior() {
        reload()
        val bm = android.graphics.Bitmap.createBitmap(60, 100, android.graphics.Bitmap.Config.ARGB_8888)
        val r1 = Photos.saveNew(bm); val r2 = Photos.saveNew(bm)
        val m = Store.createNote("Fotos", mutableListOf(Block.Text(mutableListOf(Run("a"))),
            Block.Img(r1.file, 40f, "", 5f, 10f, 60, 100, pin = true), Block.Text(mutableListOf(Run("b"))), Block.Img(r2.file, 70f, "", 20f, 0f, 60, 100)))
        waitIo(); idle()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, m.id)).setup().visible().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val fotos = ed.views.filterIsInstance<FotoView>()
        ed.selectImage(fotos[1]); idle()
        // aparece el botón "Anclar igual"
        val labels = find(act.window.decorView, android.widget.TextView::class.java).map { it.text.toString() }
        assertTrue("debe salir «Anclar igual»: $labels", labels.any { it.contains(L.t("anchorSame")) })
        fotos[1].anchorLike(fotos[0]); idle()
        val b = fotos[1].block
        assertEquals(40f, b.pct); assertEquals(5f, b.x); assertEquals(10f, b.y); assertTrue(b.pin)
    }

    /** ⏎ Escribiendo al lado de la foto: al pasar el final de la foto, el Enter manda el cursor ABAJO de la foto. */
    @Test fun enterAlLadoPasaDebajoDeLaFoto() {
        reload()
        val bm = android.graphics.Bitmap.createBitmap(60, 30, android.graphics.Bitmap.Config.ARGB_8888)
        val r = Photos.saveNew(bm)
        val m = Store.createNote("Foto", mutableListOf(Block.Img(r.file, 30f, "l", 0f, 0f, 60, 30, beside = mutableListOf(Run("uno")))))
        waitIo(); idle()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, m.id)).setup().visible().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val f = ed.views.first { it is FotoView } as FotoView
        val e = f.edits().first()
        e.requestFocus()
        e.text.append("\ndos\ntres\ncuatro\ncinco\nseis")      // ya pasó el final de la foto (que es bajita)
        act.window.decorView.let { v -> v.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1080, 2340) }
        e.setSelection(e.text.length); e.text.insert(e.text.length, "\n")
        idle(); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
        val i = ed.blocks.indexOfFirst { it is Block.Img }
        assertTrue("debe haber texto debajo de la foto", ed.blocks.getOrNull(i + 1) is Block.Text)
        assertTrue("el texto de al lado no termina en Enter: «${runsPlain((ed.blocks[i] as Block.Img).beside)}»", !runsPlain((ed.blocks[i] as Block.Img).beside).endsWith("\n"))
        assertTrue("el cursor debe estar abajo de la foto", ed.views.getOrNull(i + 1)?.edits()?.any { it.hasFocus() } == true)
    }

    /** ⌫ Dejar presionado borrar: al llegar arriba sigue borrando en el texto de AL LADO de la foto. */
    @Test fun borrarSigueAlLadoDeLaFoto() {
        reload()
        val bm = android.graphics.Bitmap.createBitmap(60, 40, android.graphics.Bitmap.Config.ARGB_8888)
        val r = Photos.saveNew(bm)
        val m = Store.createNote("Borrar", mutableListOf(Block.Img(r.file, 40f, "l", 0f, 0f, 60, 40, beside = mutableListOf(Run("Bzbz"))), Block.Text(mutableListOf(Run("")))))
        waitIo(); idle()
        val act = Robolectric.buildActivity(NoteActivity::class.java, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_ID, m.id)).setup().visible().get()
        waitIo(); idle()
        val ed = find(act.window.decorView, EditorView::class.java).first()
        val fi = ed.blocks.indexOfFirst { it is Block.Img }
        val below = ed.views[fi + 1] as TextoView
        assertTrue(ed.backAtStartOfText(below)); idle()
        val f = ed.views.first { it is FotoView } as FotoView
        val side = f.edits().first()
        assertTrue("el cursor debe estar al lado de la foto", side.hasFocus())
        assertEquals("al final de «Bzbz»", 4, side.selectionStart)
    }
}
