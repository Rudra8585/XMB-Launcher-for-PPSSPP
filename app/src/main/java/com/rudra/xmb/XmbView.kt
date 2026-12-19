package com.rudra.xmb

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.BatteryManager
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class XItem(
    val title: String,
    val icon: Bitmap? = null,
    val game: Game? = null,
    val subtitle: (() -> String?)? = null,
    val value: (() -> String?)? = null,
    /** Value picker: (key, label) pairs, the current key, and what to do on a pick. */
    val choices: (() -> List<Pair<String, String>>)? = null,
    val current: (() -> String)? = null,
    val onChoose: ((String) -> Unit)? = null,
    val action: (() -> Unit)? = null,
    val sub: XLevel? = null,
    /** A colour square shown beside the value, and beside each choice. */
    val swatch: (() -> Int)? = null,
    val choiceSwatch: ((String) -> Int)? = null,
    /** Draw the icon as it is (app bubbles), without the XMB's metallic shading. */
    val plainIcon: Boolean = false,
    /** In a game list: shown as the item's 144×80 icon, like a game's (a picture to choose from). */
    val picture: Bitmap? = null,
    /** Called when the cursor stops on the item. */
    val onFocus: (() -> Unit)? = null,
    /** The △ options panel for an item that isn't a game (a console in the Game menu). */
    val options: (() -> List<XOption>)? = null,
    /**
     * Makes the choices the PSP's colour picker: a column of colour squares down the right of the
     * screen. For each choice key, its square's (dark, light) colours, or null for a row of text.
     */
    val colourSwatch: ((String) -> IntArray?)? = null,
    /** Called as the cursor moves through the choices (with the current key again on Back), to preview them. */
    val preview: ((String) -> Unit)? = null,
    /** Like [picture], for one that comes in later (a photo's thumbnail): null until it's ready. */
    val pictureOf: (() -> Bitmap?)? = null,
)

class XLevel(
    val items: () -> List<XItem>,
    val emptyText: () -> String,
    val gameList: Boolean = false,
)

/** A slider in a dialog (see [XmbView.showSliders]): [value] 0..1 over a bar coloured by [gradient]. */
class XSlider(val label: String, var value: Float, val gradient: (Float) -> Int)

class XCategory(val title: String, val icon: Bitmap, var items: List<XItem>) {
    var sel = 0
    var anim = 0f
}

class XOption(val label: String, val action: () -> Unit)

interface XmbHost {
    fun sfx(id: Sfx.Id)
    fun onGameFocus(game: Game?)
    fun onLaunch(game: Game)
    fun gameOptions(game: Game): List<XOption>
    /**
     * Where the selected game's ICON0 is on screen, every frame it moves, so its movie can cover it:
     * [still] while the cursor rests on it (the movie plays), false while it moves away (the movie
     * fades out, carried along with it); null once it's gone.
     */
    fun onIconRect(rect: RectF?, still: Boolean)
    fun onExit()

    fun onSelectButton()
    fun onR3Button()
}

/**
 * The cross media bar. Everything is laid out on the PSP's 480x272 grid and scaled to the screen height.
 */
@SuppressLint("ViewConstructor")
class XmbView(context: Context, private val host: XmbHost, private val font: Typeface) : View(context) {
    private var cats: List<XCategory> = emptyList()
    private var cat = 0
    private var catAnim = 0f

    /** An open level; [back] is the level it was opened from, if it was opened from one. */
    private class Sub(val parent: XItem, val level: XLevel, val back: Sub? = null) {
        var sel = 0
        var anim = 0f
    }

    private var sub: Sub? = null
    private var subShown: Sub? = null // stays while the level fades out
    private var depth = 0f

    private class Popup(
        val entries: List<String>, val checked: Int, val swatches: List<Int>? = null,
        /** The PSP's colour picker (see [XItem.colourSwatch]): each row's square, or null for text. */
        val colours: ((Int) -> IntArray?)? = null,
        val onMove: ((Int) -> Unit)? = null,
        val onCancel: (() -> Unit)? = null,
        val onPick: (Int) -> Unit,
    ) {
        var sel = max(0, checked)
        var scroll = sel.toFloat() // follows sel when the list is taller than the screen
        /** Colour picker: the row shown at the top place, and where it is on its way there. */
        var top = 0f
        var topAnim = 0f
    }

    /** The open panel's width, kept while it slides away. */
    private var popupW = POPUP_W
    private var popupColours = false

    private var popup: Popup? = null
    private var popupAnim = 0f

    /**
     * Reorder mode: the selected entry is lifted off its list and carried up or down by the cursor while
     * the others slide out of its way. [list] is the working order; [pos] each entry's animated place.
     */
    private class Reorder(
        val sub: Any?, val cat: Int, val list: MutableList<XItem>,
        val canMove: (XItem) -> Boolean, val done: (List<XItem>) -> Unit,
    ) {
        val pos = HashMap<XItem, Float>()
        /** Each entry's speed, in places per second: they glide with eased starts and stops. */
        val vel = HashMap<XItem, Float>()
        var lift = 0f
    }

    private var reorder: Reorder? = null
    /** The entry just put down (by game or title, as the list is rebuilt), settling back from [dropLift]. */
    private var dropKey: String? = null
    private var dropLift = 0f
    private fun keyOf(item: XItem) = item.game?.id ?: item.title
    private val startTime = System.nanoTime()

    private class Dialog(
        val message: String, val buttons: List<String>, val onButton: (Int) -> Unit,
        val sliders: List<XSlider> = emptyList(), val onChange: () -> Unit = {},
    ) {
        var sel = 0
        val hit = ArrayList<RectF>()
        /** The focused row: a slider, or [sliders].size for the buttons. */
        var row = 0
        val bars = ArrayList<RectF>()
        val onButtons get() = row >= sliders.size
        /** The slider a finger is dragging: it keeps it until lifted, wherever it wanders. */
        var drag = -1
        /** How far above and below a bar a touch still counts: never into the next bar's reach. */
        var reach = 12f

        fun slide(i: Int, v: Float) {
            val sl = sliders.getOrNull(i) ?: return
            val n = v.coerceIn(0f, 1f)
            if (n != sl.value) { sl.value = n; onChange() }
        }
    }

    private var dialog: Dialog? = null
    private var dialogAnim = 0f

    // Game backdrop (PIC1) and overlay (PIC0).
    private var pic1: Bitmap? = null
    private var pic0: Bitmap? = null
    private var picAlpha = 0f
    private var picTarget = 0f

    private var focusedGame: Game? = null
    private var focusedItem: XItem? = null
    private val pictureTiles = java.util.WeakHashMap<Bitmap, Bitmap>()
    private var focusSince = 0L
    private var lastIconRect: RectF? = null
    private var lastIconStill = false
    /** The game whose movie may be playing (last selected while still), and where it was drawn this frame. */
    private var movieItem: XItem? = null
    private var movieItemRect: RectF? = null
    /** Where the selected game's box was drawn this frame. */
    private var selItemRect: RectF? = null
    private var lastFrame = 0L
    private var s = 1f // pixels per PSP pixel
    private var vw = 480f // visible width in PSP pixels

    private val iconCache = HashMap<String, Bitmap?>()
    private val decoder = Executors.newSingleThreadExecutor()

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    // Linear, subpixel-positioned glyphs: hinted glyphs change their spacing when a label stops
    // animating and is re-rasterised at its final size.
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = font
        color = Color.WHITE
        setShadowLayer(2.5f, 0f, 0.8f, 0x99000000.toInt())
    }
    /** Theme Settings › Font: the menu's lettering, changed in place. */
    fun setFont(t: Typeface) { text.typeface = t; invalidate() }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clockFmt12 = SimpleDateFormat("M/d h:mm a", Locale.US)
    private val clockFmt24 = SimpleDateFormat("M/d H:mm", Locale.US)
    var clock24 = true

    private val gestures = GestureDetector(context, Gestures())

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        // Android's own focus tint would lay a white film over the whole menu after D-pad use.
        defaultFocusHighlightEnabled = false
    }

    /** The top bar (clock, battery) drawn on another full-screen view, such as the bubble tabs. */
    fun drawStatusBar(c: Canvas) {
        c.save()
        c.scale(s, s)
        drawClock(c)
        c.restore()
    }

    // ---------------------------------------------------------------- public API

    fun setCategories(list: List<XCategory>, start: Int) {
        cats = list
        cat = start.coerceIn(0, list.size - 1)
        catAnim = cat.toFloat()
        invalidate()
    }

    /** Re-reads dynamic levels (the game list) after the library changes. */
    fun refresh() {
        sub?.let { s -> s.sel = s.sel.coerceIn(0, max(0, s.level.items().size - 1)) }
        updateFocus()
        invalidate()
    }

    fun showPics(p1: Bitmap?, p0: Bitmap?) {
        if (p1 != null || p0 != null) {
            pic1 = p1; pic0 = p0; picTarget = 1f
        } else picTarget = 0f
        invalidate()
    }

    fun showDialog(message: String, buttons: List<String>, selected: Int = 0, onButton: (Int) -> Unit) {
        dialog = Dialog(message, buttons, onButton).also { it.sel = selected }
        updateFocus()
        invalidate()
    }

    /**
     * A dialog of sliders over OK and Cancel: Up and Down pick a slider, Left and Right (or a drag) move
     * it, calling [onChange] as it goes; ○ or OK gives 0 to [onButton], × or Cancel gives 1.
     */
    fun showSliders(message: String, sliders: List<XSlider>, onChange: () -> Unit, onButton: (Int) -> Unit) {
        dialog = Dialog(message, listOf("OK", "Cancel"), onButton, sliders, onChange)
        updateFocus()
        invalidate()
    }

    fun closeDialog() {
        dialog = null
        updateFocus()
        invalidate()
    }

    val hasDialog get() = dialog != null

    // What a tour over the menu (TourView) watches.
    /** The category the cursor is on, and the item in the open list (or the category). */
    val categoryIndex get() = cat
    val selectedItem get() = selectedIndex()
    /** A list is open (a level below a category). */
    val inLevel get() = sub != null
    /** Nothing open: the main menu, ready for the next move. */
    val atTop get() = sub == null && popup == null && dialog == null

    /** The options panel (or a dialog) is open: only it takes touches. */
    val hasPopup get() = popup != null || dialog != null
    /** Performance Mode: the breathing halo is redrawn less often. */
    var lowPower = false

    // Menu (icons, lists, game art) and clock opacity, so boot and game boot can fade them separately.
    private var menuAlpha = 1f
    private var menuTarget = 1f
    private var clockAlpha = 1f
    private var clockTarget = 1f
    private var chromeSpeed = 6f

    /** Fades the menu and clock towards the given opacities; [instant] jumps straight there. */
    fun setChrome(menu: Float, clock: Float, instant: Boolean = false, speed: Float = 6f) {
        menuTarget = menu; clockTarget = clock; chromeSpeed = speed
        if (instant) { menuAlpha = menu; clockAlpha = clock }
        invalidate()
    }

    fun showOptions(options: List<XOption>) {
        if (options.isEmpty()) return
        host.sfx(Sfx.Id.NOTICE)
        popup = Popup(options.map { it.label }, -1) { i -> options[i].action() }
        popupW = POPUP_W
        popupColours = false
        updateFocus()
        invalidate()
    }

    /** Opens [level] under [parent], for items whose action decides whether to enter it. */
    fun openLevel(parent: XItem, level: XLevel) {
        sub = Sub(parent, level, sub)
        subShown = sub
        updateFocus()
        invalidate()
    }

    /**
     * Lifts the selected entry so Up and Down carry it to a new place (only past entries [canMove]
     * allows); ○, ×, △ or a tap puts it down and hands [done] the new order.
     */
    fun startReorder(canMove: (XItem) -> Boolean = { true }, done: (List<XItem>) -> Unit) {
        if (dialog != null || popup != null) return
        val list = items().toMutableList()
        val item = list.getOrNull(selectedIndex()) ?: return
        if (!canMove(item)) return
        reorder = Reorder(sub, cat, list, canMove, done).also { r -> list.forEachIndexed { i, it -> r.pos[it] = i.toFloat() } }
        host.sfx(Sfx.Id.OK)
        updateFocus() // the game's movie, music and backdrop fade while it is carried
        invalidate()
    }

    val reordering get() = reorder != null

    private fun finishReorder() {
        val r = reorder ?: return
        reorder = null
        r.list.getOrNull(selectedIndex())?.let { dropKey = keyOf(it); dropLift = r.lift }
        host.sfx(Sfx.Id.OK)
        r.done(r.list.toList())
        updateFocus()
        invalidate()
    }

    private fun reorderMove(dy: Int) {
        val r = reorder ?: return
        val i = selectedIndex()
        val j = i + dy
        if (j !in r.list.indices || !r.canMove(r.list[j])) return
        java.util.Collections.swap(r.list, i, j)
        setSelected(j)
        host.sfx(if (dy < 0) Sfx.Id.UP else Sfx.Id.DOWN)
        invalidate()
    }

    /** The entry being carried, and how far it is lifted (0..1). */
    private fun lifted(item: XItem): Float = reorder?.let { r -> if (r.list.getOrNull(selectedIndex()) === item) r.lift else 0f }
        ?: if (dropLift > 0f && dropKey == keyOf(item)) dropLift else 0f

    /** Where [item] (at [j]) is drawn: its sliding place while reordering. */
    private fun placeOf(item: XItem, j: Int): Float = reorder?.pos?.get(item) ?: j.toFloat()

    /** Draws [draw] raised, slightly enlarged about ([px], [py]) and bobbing, for the carried entry. */
    private inline fun withLift(c: Canvas, lift: Float, px: Float, py: Float, draw: (Float) -> Unit) {
        if (lift <= 0f) { draw(0f); return }
        val t = (System.nanoTime() - startTime) / 1e9f
        val dy = -5f * lift + kotlin.math.sin(t * 2.6f) * 1.6f * lift
        c.save()
        val k = 1f + 0.07f * lift
        c.scale(k, k, px, py + dy)
        draw(dy)
        c.restore()
    }

    /** Leaves any sub level, e.g. when the game folder changes. */
    /** Back to the main menu, on category [cat] if given (Game is the one with the most to show). */
    fun popToRoot(category: String? = null) {
        if (category != null) cats.indexOfFirst { it.title == category }.takeIf { it >= 0 }?.let { cat = it }
        sub = null
        popup?.onCancel?.invoke()
        popup = null
        updateFocus()
        invalidate()
    }

    // ---------------------------------------------------------------- navigation

    private fun items(): List<XItem> {
        reorder?.let { r -> if (r.sub === sub && (sub != null || r.cat == cat)) return r.list }
        return sub?.level?.items?.invoke() ?: cats.getOrNull(cat)?.items ?: emptyList()
    }

    private fun selectedIndex() = sub?.sel ?: cats.getOrNull(cat)?.sel ?: 0

    private fun setSelected(i: Int) {
        val s = sub
        if (s != null) s.sel = i else cats.getOrNull(cat)?.sel = i
    }

    private fun move(dy: Int) {
        val list = items()
        if (list.isEmpty()) return
        val next = (selectedIndex() + dy).coerceIn(0, list.size - 1)
        if (next == selectedIndex()) return
        setSelected(next)
        host.sfx(if (dy < 0) Sfx.Id.UP else Sfx.Id.DOWN)
        updateFocus()
        invalidate()
    }

    private fun moveCategory(dx: Int) {
        if (sub != null) return
        val next = (cat + dx).coerceIn(0, cats.size - 1)
        if (next == cat) return
        cat = next
        host.sfx(if (dx < 0) Sfx.Id.UP else Sfx.Id.DOWN)
        updateFocus()
        invalidate()
    }

    private fun confirm() {
        val item = items().getOrNull(selectedIndex()) ?: return
        when {
            item.game != null -> host.onLaunch(item.game)
            item.sub != null -> {
                host.sfx(Sfx.Id.OK)
                sub = Sub(item, item.sub, sub)
                subShown = sub
            }
            item.action != null -> { host.sfx(Sfx.Id.OK); item.action.invoke() } // its choices are under △
            item.choices != null -> openChoices(item)
        }
        updateFocus()
        invalidate()
    }

    private fun openChoices(item: XItem) {
        val choices = item.choices?.invoke() ?: return
        val cur = item.current?.invoke()
        host.sfx(Sfx.Id.NOTICE)
        val p = Popup(
            choices.map { it.second }, choices.indexOfFirst { it.first == cur },
            item.choiceSwatch?.let { sw -> choices.map { sw(it.first) } },
            colours = item.colourSwatch?.let { cs -> { i: Int -> cs(choices[i].first) } },
            onMove = item.preview?.let { pv -> { i: Int -> pv(choices[i].first) } },
            onCancel = item.preview?.let { pv -> { cur?.let { pv(it) } } },
        ) { i -> item.onChoose?.invoke(choices[i].first) }
        if (p.colours != null) {
            // As on the PSP: the current colour one place below the top of the list where it can be.
            p.top = (p.sel - 1f).coerceIn(0f, colourMaxTop(p))
            p.topAnim = p.top
        }
        popup = p
        popupW = if (p.colours != null) COLOUR_W else POPUP_W
        popupColours = p.colours != null
    }

    /** Steps back out of the open level, as Back does, after a choice was made in it. */
    fun closeLevel() {
        val sb = sub ?: return
        sub = sb.back
        sub?.let { subShown = it }
        updateFocus()
        invalidate()
    }

    private fun back() {
        when {
            dialog != null -> { dialog!!.let { d -> d.onButton(d.buttons.size - 1) } }
            popup != null -> { popup?.onCancel?.invoke(); popup = null; host.sfx(Sfx.Id.NOTICE_BACK) }
            sub != null -> {
                sub = sub!!.back
                sub?.let { subShown = it } // back to the level this one was opened from
                host.sfx(Sfx.Id.CANCEL)
            }
            else -> host.onExit()
        }
        updateFocus()
        invalidate()
    }

    private fun options() {
        if (dialog != null || popup != null) return
        val item = items().getOrNull(selectedIndex()) ?: return
        when {
            item.game != null -> showOptions(host.gameOptions(item.game))
            item.options != null -> showOptions(item.options.invoke())
            item.choices != null -> openChoices(item)
        }
        invalidate()
    }

    private fun popupPick() {
        val p = popup ?: return
        popup = null
        host.sfx(Sfx.Id.OK)
        p.onPick(p.sel)
        updateFocus()
        invalidate()
    }

    private fun updateFocus() {
        val s = sub
        val item = if (s != null && popup == null && dialog == null && reorder == null) s.level.items().getOrNull(s.sel) else null
        val game = item?.game
        if (game !== focusedGame) {
            focusedGame = game
            focusSince = System.nanoTime()
            host.onGameFocus(game)
        }
        // After the game: leaving a game clears its backdrop, which must not undo a picture's own.
        if (item !== focusedItem) {
            val was = focusedItem
            focusedItem = item
            focusSince = System.nanoTime()
            item?.onFocus?.invoke()
            // Leaving pictures that showed themselves as the backdrop: the backdrop goes with them.
            if (item?.onFocus == null && was?.onFocus != null) showPics(null, null)
        }
    }

    // ---------------------------------------------------------------- input

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (reorder != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> reorderMove(-1)
                KeyEvent.KEYCODE_DPAD_DOWN -> reorderMove(1)
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE,
                KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_MENU -> finishReorder()
                else -> {}
            }
            return true
        }
        val d = dialog
        val p = popup
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> when {
                d != null -> if (d.sliders.isNotEmpty() && d.row > 0) { d.row--; host.sfx(Sfx.Id.UP) }
                p != null -> popupStep(p, -1)
                else -> move(-1)
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> when {
                d != null -> if (d.sliders.isNotEmpty() && d.row < d.sliders.size) { d.row++; host.sfx(Sfx.Id.DOWN) }
                p != null -> popupStep(p, 1)
                else -> move(1)
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> when {
                d != null && !d.onButtons -> d.slide(d.row, d.sliders[d.row].value - sliderStep(event))
                d != null -> { d.sel = max(0, d.sel - 1); host.sfx(Sfx.Id.UP) }
                p != null -> {}
                sub != null -> back()
                else -> moveCategory(-1)
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> when {
                d != null && !d.onButtons -> d.slide(d.row, d.sliders[d.row].value + sliderStep(event))
                d != null -> { d.sel = min(d.buttons.size - 1, d.sel + 1); host.sfx(Sfx.Id.DOWN) }
                p != null -> {}
                else -> moveCategory(1)
            }
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE -> when {
                event.repeatCount > 0 -> {} // held down: a list it just opened isn't picked from as well
                d != null -> d.onButton(if (d.onButtons) d.sel else 0)
                p != null -> popupPick()
                else -> confirm()
            }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> back()
            KeyEvent.KEYCODE_BUTTON_SELECT -> if (d == null && p == null) { host.sfx(Sfx.Id.OK); host.onSelectButton() }
            KeyEvent.KEYCODE_BUTTON_THUMBR -> if (d == null && p == null) { host.sfx(Sfx.Id.OK); host.onR3Button() }
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BUTTON_X -> {
                if (p != null) back() else options()
            }
            else -> return super.onKeyDown(keyCode, event)
        }
        invalidate()
        return true
    }

    /** Held keys speed up after a moment, so a slider crosses its bar in about two seconds. */
    private fun sliderStep(e: KeyEvent) = if (e.repeatCount > 6) 0.025f else 1f / 120f

    /** A finger on a slider's bar sets it straight away. */
    private fun touchSlider(d: Dialog, x: Float, y: Float): Boolean {
        d.bars.getOrNull(d.drag)?.let { r ->
            d.slide(d.drag, (x - r.left) / r.width())
            invalidate()
            return true
        }
        d.bars.forEachIndexed { i, r ->
            if (y in r.centerY() - d.reach..r.centerY() + d.reach && x in r.left - 12f..r.right + 12f) {
                d.drag = i
                d.row = i
                d.slide(i, (x - r.left) / r.width())
                invalidate()
                return true
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        dialog?.takeIf { it.sliders.isNotEmpty() }?.let { d ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { d.drag = -1; if (touchSlider(d, event.x / s, event.y / s)) return true }
                MotionEvent.ACTION_MOVE -> if (d.drag >= 0 && touchSlider(d, event.x / s, event.y / s)) return true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (d.drag >= 0) { d.drag = -1; return true }
            }
        }
        if (reorder != null) {
            if (event.actionMasked == MotionEvent.ACTION_UP) finishReorder() // a tap puts the entry down
            return true
        }
        gestures.onTouchEvent(event)
        return true
    }

    private inner class Gestures : GestureDetector.SimpleOnGestureListener() {
        private var accX = 0f
        private var accY = 0f
        private var axis = 0 // 0 undecided, 1 horizontal, 2 vertical

        override fun onDown(e: MotionEvent): Boolean {
            accX = 0f; accY = 0f; axis = 0
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (dialog != null) return true
            // With the options panel open, only a drag that starts on it moves it; nothing else moves.
            if (popup != null && (e1 == null || e1.x / s < vw - popupW)) return true
            accX += dx; accY += dy
            if (axis == 0 && (abs(accX) > 12 * s || abs(accY) > 12 * s)) axis = if (abs(accX) > abs(accY)) 1 else 2
            val p = popup
            if (axis == 1 && p == null) {
                val step = 60 * s
                while (accX > step) { accX -= step; moveCategory(1) }
                while (accX < -step) {
                    accX += step
                    if (sub != null) { back(); accX = 0f } else moveCategory(-1)
                }
            } else if (axis == 2) {
                val step = (if (sub?.level?.gameList == true) 58 else 38) * s
                while (accY > step) {
                    accY -= step
                    if (p != null) popupStep(p, 1) else move(1)
                }
                while (accY < -step) {
                    accY += step
                    if (p != null) popupStep(p, -1) else move(-1)
                }
            }
            invalidate()
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            tap(e.x / s, e.y / s)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (popup == null && dialog == null) options()
        }
    }

    private fun tap(x: Float, y: Float) {
        dialog?.let { d ->
            if (touchSlider(d, x, y)) return
            d.hit.forEachIndexed { i, r -> if (r.contains(x, y)) { d.sel = i; d.onButton(i); return } }
            return
        }
        popup?.let { p ->
            // A tap on the left half of the screen closes the panel, like Back; between it and the panel, nothing.
            if (x < vw / 2) { back(); return }
            if (x < vw - popupW) return
            if (p.colours != null) {
                // A tap shows a colour; a second tap on it chooses it.
                val i = ((y - COLOUR_Y0) / COLOUR_ROW + p.topAnim).roundToInt()
                if (i in p.entries.indices) { if (i == p.sel) popupPick() else popupStep(p, i - p.sel) }
                return
            }
            val i = kotlin.math.floor((y - popupTop(p)) / POPUP_ROW + 0.5f).toInt()
            if (i in p.entries.indices) {
                p.sel = i
                popupPick()
            }
            return
        }
        val colX = colX()
        if (sub != null && x < (if (sub?.level?.gameList == true) SUB_LEFT - 4f else SUB_ITEM_X - 40f)) { back(); return }
        if (sub == null && abs(y - CAT_Y) < 30) {
            val i = ((x - colX) / CAT_SP + cat).roundToInt()
            if (i in cats.indices) {
                if (i == cat) return
                moveCategory(i - cat)
            }
            return
        }
        // Items: find the one under the finger.
        val list = items()
        val game = sub?.level?.gameList == true
        val sel = selectedIndex()
        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in list.indices) {
            val iy = itemY(i - sel.toFloat(), game, sub != null)
            val half = if (i == sel) (if (game) 42f else 28f) else (if (game) 28f else 20f)
            val d = abs(y - iy)
            if (d < half && d < bestD) { best = i; bestD = d }
        }
        if (best < 0) return
        if (best == sel) confirm() else {
            setSelected(best)
            host.sfx(if (best < sel) Sfx.Id.UP else Sfx.Id.DOWN)
            updateFocus()
            invalidate()
        }
    }

    // ---------------------------------------------------------------- layout

    // Where the PSP puts it (0.229 of its width), measured on a 16:9 screen at most: on wider phones the
    // menu keeps the same place as on a 16:9 PC screen, rather than drifting right with the extra width.
    private fun colX() = max(96f, min(vw, SCREEN_H * 16f / 9f) * 0.229f)

    /**
     * Vertical center of an item [rel] places from the selected one. The gaps are the PSP's: in a
     * category the item above the selected one sits over the category icon, near the top edge; a
     * sub level ([inSub]) spaces its items evenly.
     */
    private fun itemY(rel: Float, game: Boolean, inSub: Boolean = false): Float {
        val selY = SEL_Y
        // Measured on the PSP: a category's list runs 65 apart, the entry above the bar 126 up.
        val gapBelow = when { game -> 72f; inSub -> 55f; else -> 65f }
        val gapAbove = when { game -> 74f; inSub -> 55f; else -> 126f }
        val spacing = when { game -> 58f; inSub -> 55f; else -> 65f }
        return when {
            rel >= 1f -> selY + gapBelow + (rel - 1f) * spacing
            rel >= 0f -> selY + gapBelow * rel
            rel > -1f -> selY + gapAbove * rel
            else -> selY - gapAbove + (rel + 1f) * spacing
        }
    }

    /** Moves the panel's cursor [d] rows, previewing the choice it lands on. */
    private fun popupStep(p: Popup, d: Int) {
        val n = (p.sel + d).coerceIn(0, p.entries.size - 1)
        if (n == p.sel) return
        p.sel = n
        host.sfx(if (d < 0) Sfx.Id.UP else Sfx.Id.DOWN)
        if (p.colours != null) {
            // The list only scrolls once the cursor reaches its top or bottom place.
            val below = (COLOUR_BOTTOM - COLOUR_Y0) / COLOUR_ROW
            val above = (COLOUR_Y0 - COLOUR_TOP) / COLOUR_ROW
            p.top = p.top.coerceIn(n - below, n + above).coerceIn(0f, colourMaxTop(p))
        }
        p.onMove?.invoke(n)
    }

    private fun colourMaxTop(p: Popup) = max(0f, p.entries.size - 1 - (COLOUR_BOTTOM - COLOUR_Y0) / COLOUR_ROW)

    private fun popupTop(p: Popup): Float {
        val full = (p.entries.size - 1) * POPUP_ROW
        return if (full <= SCREEN_H - 60f) SCREEN_H / 2 - full / 2 else SCREEN_H / 2 - p.scroll * POPUP_ROW
    }

    // ---------------------------------------------------------------- drawing

    private fun approach(v: Float, target: Float, dt: Float, speed: Float = 11f): Float {
        val n = v + (target - v) * (1f - exp(-dt * speed))
        return if (abs(target - n) < 0.002f) target else n
    }

    /**
     * Moves a reordered entry towards its place [to] on a critically damped spring: it eases out of
     * rest and settles without overshoot, so neighbours glide aside instead of jumping into motion.
     */
    private fun spring(r: Reorder, item: XItem, to: Float, dt: Float) {
        var x = r.pos[item] ?: to
        var v = r.vel[item] ?: 0f
        // Small steps keep the spring steady on slow frames.
        val steps = kotlin.math.ceil(dt / 0.008f).toInt().coerceAtLeast(1)
        val h = dt / steps
        repeat(steps) {
            val a = SPRING_W * SPRING_W * (to - x) - 2f * SPRING_W * v
            v += a * h
            x += v * h
        }
        if (abs(to - x) < 0.002f && abs(v) < 0.02f) { x = to; v = 0f }
        r.pos[item] = x
        r.vel[item] = v
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0.016f else min(0.05f, (now - lastFrame) / 1e9f)
        lastFrame = now
        s = height / SCREEN_H
        vw = width / s

        // Animations.
        catAnim = approach(catAnim, cat.toFloat(), dt)
        cats.forEach { it.anim = approach(it.anim, it.sel.toFloat(), dt) }
        sub?.let { it.anim = approach(it.anim, it.sel.toFloat(), dt) }
        reorder?.let { r ->
            r.lift = approach(r.lift, 1f, dt, 9f)
            r.list.forEachIndexed { i, it -> spring(r, it, i.toFloat(), dt) }
        }
        if (dropLift > 0f) dropLift = approach(dropLift, 0f, dt, 10f)
        depth = approach(depth, if (sub != null) 1f else 0f, dt, 9f)
        if (sub == null && depth == 0f) subShown = null
        popupAnim = approach(popupAnim, if (popup != null) 1f else 0f, dt, 14f)
        popup?.let { it.scroll = approach(it.scroll, it.sel.toFloat(), dt, 14f); it.topAnim = approach(it.topAnim, it.top, dt, 16f) }
        dialogAnim = approach(dialogAnim, if (dialog != null) 1f else 0f, dt, 14f)
        picAlpha = approach(picAlpha, picTarget, dt, 3.5f)
        if (picAlpha == 0f && picTarget == 0f) { pic1 = null; pic0 = null }
        menuAlpha = approach(menuAlpha, menuTarget, dt, chromeSpeed)
        clockAlpha = approach(clockAlpha, clockTarget, dt, chromeSpeed)

        glowing = false
        fading = false
        marquee = false
        canvas.save()
        canvas.scale(s, s)
        if (menuAlpha > 0f) {
            val layer = if (menuAlpha < 1f) canvas.saveLayerAlpha(0f, 0f, vw, SCREEN_H, (menuAlpha * 255).toInt()) else -1
            drawPics(canvas)
            drawMain(canvas)
            subShown?.let { drawSub(canvas, it) }
            if (layer >= 0) canvas.restoreToCount(layer)
        }
        // The PSP's colour list runs up the whole right edge, so the clock steps aside for it.
        val clockShown = clockAlpha * (if (popupColours) 1f - popupAnim else 1f)
        if (clockShown > 0f) {
            val layer = if (clockShown < 1f) canvas.saveLayerAlpha(0f, 0f, vw, 40f, (clockShown * 255).toInt()) else -1
            drawClock(canvas)
            if (layer >= 0) canvas.restoreToCount(layer)
        }
        if (menuAlpha > 0f) drawOptionsHint(canvas)
        if (popupAnim > 0f) drawPopup(canvas)
        if (dialogAnim > 0f) drawDialog(canvas)
        canvas.restore()

        reportIconRect()
        // Keep animating while anything moves; the clock and waves don't need this view to redraw often.
        when {
            isAnimating() -> postInvalidateOnAnimation()
            glowing -> postInvalidateDelayed(if (lowPower) GLOW_FRAME_MS * 2 else GLOW_FRAME_MS) // the breathing halo is smooth at 30 fps
            charging && clockAlpha > 0f -> postInvalidateDelayed(CHARGE_FRAME_MS) // the filling battery
            else -> postInvalidateDelayed(1000) // the clock
        }
    }

    private fun isAnimating(): Boolean {
        if (fading || marquee || reorder != null || dropLift > 0f) return true
        if (catAnim != cat.toFloat() || popupAnim != (if (popup != null) 1f else 0f)) return true
        if (dialogAnim != (if (dialog != null) 1f else 0f) || picAlpha != picTarget) return true
        if (menuAlpha != menuTarget || clockAlpha != clockTarget) return true
        if (popup?.let { it.scroll != it.sel.toFloat() || it.topAnim != it.top } == true) return true
        if (depth != (if (sub != null) 1f else 0f)) return true
        if (cats.any { it.anim != it.sel.toFloat() }) return true
        return sub?.let { it.anim != it.sel.toFloat() } ?: false
    }

    /**
     * The middle part of [b] with the [aspect] (width / height) it is drawn at; null (all of it) when
     * it already has about that shape, as PSP icons do: cropping them by a rounded pixel that changes
     * while the icon grows made them shake.
     */
    private fun cropTo(b: Bitmap, aspect: Float): Rect? {
        val w = b.width
        val h = b.height
        if (abs(w.toFloat() / h / aspect - 1f) < 0.02f) return null
        return if (w.toFloat() / h > aspect) {
            val cw = (h * aspect).toInt()
            Rect((w - cw) / 2, 0, (w + cw) / 2, h)
        } else {
            val ch = (w / aspect).toInt()
            Rect(0, (h - ch) / 2, w, (h + ch) / 2)
        }
    }

    /** Forgets loaded game icons, after one was changed. */
    fun clearIconCache() {
        iconCache.clear()
        invalidate()
    }

    /**
     * Forgets the icons of games whose pictures are fetched while the list is up (PS1, PS2), so new
     * ones show; PSP icons come off the disc once and stay.
     */
    fun forgetIcons(idPrefix: String) {
        iconCache.keys.removeAll { it.startsWith(idPrefix) }
        invalidate()
    }

    private fun drawPics(c: Canvas) {
        if (picAlpha <= 0f) return
        val a = (picAlpha * 255).toInt()
        pic1?.let { b ->
            // Fill the whole screen, as the PSP does; pictures of another shape are cropped, not stretched.
            bmpPaint.alpha = a
            c.drawBitmap(b, cropTo(b, vw / SCREEN_H), RectF(0f, 0f, vw, SCREEN_H), bmpPaint)
        }
        pic0?.let { b ->
            bmpPaint.alpha = a
            val x = max(SUB_LEFT + 148f, vw - b.width - 6f)
            c.drawBitmap(b, null, RectF(x, 46f, x + b.width, 46f + b.height), bmpPaint)
        }
        bmpPaint.alpha = 255
    }

    private fun drawMain(c: Canvas) {
        val colX = colX()
        // Opening a sub level slides the bar left. A game list pushes the category icon half off-screen;
        // any other list leaves the parent column in view, its labels hidden, as the PSP does.
        val gameSub = subShown?.level?.gameList == true
        val parentX = if (gameSub) 0f else PARENT_X
        val shift = -depth * (colX - parentX)
        val fade = 1f - depth

        // Item columns of the current (and, while sliding, the neighbouring) category,
        // drawn first so items scrolling up pass behind the category icons.
        for (i in cats.indices) {
            val rel = i - catAnim
            if (abs(rel) >= 1f) continue
            val catFade = 1f - abs(rel)
            val category = cats[i]
            val x = colX + rel * CAT_SP + shift
            val list = reorder?.takeIf { it.sub == null && it.cat == i }?.list ?: category.items
            for (j in list.indices) {
                val item = list[j]
                val r = placeOf(item, j) - category.anim
                val y = itemY(r, false)
                if (y < -40 || y > SCREEN_H + 40) continue
                val a = if (gameSub) fade else lerp(1f, if (abs(r) < 0.5f) 1f else 0.5f, depth)
                withLift(c, lifted(item), x, y) { dy -> drawItem(c, item, x, y + dy, r, catFade * a, labels = fade) }
            }
        }

        // Category row.
        for (i in cats.indices) {
            val rel = i - catAnim
            val x = colX + rel * CAT_SP + shift
            if (x < -60 || x > vw + 60) continue
            val f = (1f - abs(rel)).coerceIn(0f, 1f)
            // Fitted to the PSP's footprint (its selected category icon is about 48 × 35), unselected ones smaller.
            val size = fitSize(cats[i].icon, lerp(40f, 48f, f), lerp(30f, 35f, f))
            val current = i == cat
            drawIcon(c, cats[i].icon, x, CAT_Y, size, lerp(0.8f, 1f, f) * (if (current) 1f else fade))
            val labelA = f * (if (gameSub || !current) fade else 1f)
            if (labelA > 0.01f) {
                text.textSize = 12f
                text.textAlign = Paint.Align.CENTER
                textAlpha((labelA * 255).toInt())
                c.drawText(cats[i].title, x, CAT_Y + 31f, text)
            }
        }

        // The small marker the PSP leaves beside an open sub level.
        if (depth > 0.01f) {
            val a = (depth * 255).toInt()
            fill.color = Color.WHITE // full paint alpha, so the gradient alone sets the opacity
            fill.shader = LinearGradient(5.5f, 0f, 11f, 0f,
                intArrayOf(Color.argb(a, 255, 255, 255), Color.argb(a, 255, 255, 255), Color.argb(a / 5, 255, 255, 255)),
                floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
            // Beside the screen edge for a game list; between the two columns for any other list.
            val tip = if (gameSub) 5.5f else SUB_ITEM_X - 37f
            val base = if (gameSub) 11f else tip + 8f
            val half = if (gameSub) 4.5f else 5.5f
            if (!gameSub) fill.shader = LinearGradient(tip, 0f, base, 0f,
                intArrayOf(Color.argb(a, 255, 255, 255), Color.argb(a, 255, 255, 255), Color.argb(a / 5, 255, 255, 255)),
                floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
            arrow.reset()
            arrow.moveTo(base, SEL_Y - half); arrow.lineTo(tip, SEL_Y); arrow.lineTo(base, SEL_Y + half); arrow.close()
            c.drawPath(arrow, fill)
            fill.shader = null
        }
    }

    private val arrow = android.graphics.Path()

    private fun drawSub(c: Canvas, sub: Sub) {
        val list = reorder?.takeIf { it.sub === sub }?.list ?: sub.level.items()
        val slide = (1f - depth) * 50f
        val x = (if (sub.level.gameList) SUB_LEFT else SUB_ITEM_X) + slide
        val alpha = depth
        if (list.isEmpty()) {
            text.textSize = 13f
            text.textAlign = Paint.Align.LEFT
            textAlpha((alpha * 255).toInt())
            c.drawText(sub.level.emptyText(), SUB_ITEM_X - 10f + slide, SEL_Y + 5f, text)
            return
        }
        for (j in list.indices) {
            val item = list[j]
            val r = placeOf(item, j) - sub.anim
            val y = itemY(r, sub.level.gameList, true)
            if (y < -60 || y > SCREEN_H + 60) continue
            val px = if (sub.level.gameList) x + 72f else x
            withLift(c, lifted(item), px, y) { dy ->
                if (sub.level.gameList) {
                    val rect = drawGame(c, item, x, y + dy, r, alpha)
                    val onScreen = RectF(rect.left * s, rect.top * s, rect.right * s, rect.bottom * s)
                    if (item === movieItem) movieItemRect = onScreen
                    if (j == sub.sel) selItemRect = onScreen
                } else drawItem(c, item, x, y + dy, r, alpha, inSub = true)
            }
        }
    }

    /**
     * One menu entry. [labels] fades its text (the parent column keeps only its icons while a list is
     * open); entries of a sub level ([inSub]) have smaller icons with their text closer, as on the PSP.
     */
    private fun drawItem(c: Canvas, item: XItem, x: Float, y: Float, rel: Float, alpha: Float, labels: Float = 1f, inSub: Boolean = false) {
        val f = (1f - abs(rel)).coerceIn(0f, 1f)
        // A list's own icons are small badges, as on the PSP; the category's list has icons about 48 × 35.
        val size = item.icon?.let {
            when {
                inSub -> lerp(25f, 28f, f)
                // Small by design: fitted to a smaller box (the PSP's card is 29 by 21 of its pixels).
                it in naturalIcons -> fitSize(it, lerp(28f, 29.5f, f), lerp(20f, 21.5f, f))
                // Every other list icon is shrunk by the same amount the card was (to about 0.62).
                else -> fitSize(it, lerp(28f, 29.8f, f), lerp(20.5f, 21.7f, f))
            }
        } ?: 0f
        item.icon?.let {
            drawIconGlow(c, it, x, y, size, alpha * labels * glowIn(f))
            // As on the PSP the icon's face stays as it is; the glow shows round it and through its holes.
            // and, on the same beat, the icon itself glows white hot, its shadow gone at the peak.
            val hot = if (item.plainIcon) 0f else labels * glowIn(f) * pulse()
            drawIcon(c, it, x, y, size, alpha * lerp(0.8f, 1f, f), item.plainIcon, hot)
        }
        // While an option list is open the PSP names only the entry it belongs to, and shows no values.
        val listOpen = if (inSub) popupAnim else 0f
        val ta = alpha * labels * lerp(0.82f, 1f, f) * (if (f < 0.5f) 1f - listOpen else 1f)
        if (ta <= 0.01f) return
        text.textAlign = Paint.Align.LEFT
        text.textSize = lerp(14f, 16f, f)
        textAlpha((ta * 255).toInt())
        val tx = x + (if (inSub) 23f else 32f)
        val subtitle = if (f > 0.5f) item.subtitle?.invoke() else null
        if (subtitle == null) {
            c.drawText(item.title, tx, y + 5.5f, text)
            // As on the PSP, the chosen setting is underlined out to the edge of the screen, its value
            // sitting on the line.
            if (inSub && f > 0f && item.value != null) {
                fill.color = Color.WHITE
                fill.alpha = (ta * f * 210).toInt()
                c.drawRect(tx, y + 9.4f, vw, y + 10.1f, fill)
            }
        } else {
            // PSP detail block: title, a hairline out to the edge of the screen, then the detail.
            c.drawText(item.title, tx, y - 5f, text)
            fill.color = Color.WHITE
            fill.alpha = (ta * f * 210).toInt()
            c.drawRect(tx, y - 1.6f, vw - 12f, y - 0.9f, fill)
            text.textSize = 12.5f
            textAlpha((ta * f * 255).toInt())
            drawDetail(c, item, subtitle, tx, y + 13f, vw - tx - 20f)
        }
        item.value?.invoke()?.let { v ->
            text.textSize = 12f
            text.textAlign = Paint.Align.RIGHT
            val right = min(vw - 24f, tx + 300f)
            val vy = if (subtitle != null) y - 5f else y + 5f // on the title line, clear of the detail
            // A row scrolled up to the top lets its value fade before it reaches the clock.
            val va = ta * (1f - listOpen) * ((vy - 24f) / 14f).coerceIn(0f, 1f)
            textAlpha((va * 220).toInt())
            c.drawText(v, right, vy, text)
            item.swatch?.invoke()?.let { drawSwatch(c, it, right - text.measureText(v) - 15f, vy - 4.5f, va) }
        }
    }

    /** Draws a game's box; returns where (in PSP pixels). */
    private fun drawGame(c: Canvas, item: XItem, x: Float, y: Float, rel: Float, alpha: Float): RectF {
        val f = (1f - abs(rel)).coerceIn(0f, 1f)
        val w = lerp(96f, 144f, f)
        val h = w * 80f / 144f
        val cx = x + 72f // unselected icons line up on the centre of the selected box
        val rect = RectF(cx - w / 2, y - h / 2, cx + w / 2, y + h / 2)
        val bmp = item.game?.let { gameIcon(it) } ?: (item.picture ?: item.pictureOf?.invoke())?.let { p ->
            // Weakly kept: a tile that is the picture itself would keep it (its key) for ever.
            pictureTiles[p] ?: tile(p).also { t -> if (t !== p) pictureTiles[p] = t }
        }
        drawRectGlow(c, rect, alpha * glowIn(f))
        bmpPaint.alpha = (alpha * 255).toInt()
        if (bmp != null) {
            // Every icon takes the PSP's 144×80 shape: other pictures are cropped to it, at full quality.
            c.drawBitmap(bmp, cropTo(bmp, rect.width() / rect.height()), rect, bmpPaint)
        } else {
            // No ICON0: the PSP shows a plain icon for the content type.
            item.icon?.let { drawIcon(c, it, rect.centerX(), rect.centerY(), h * 0.9f, alpha) }
        }
        bmpPaint.alpha = 255
        // Only the hovered entry is named, a second after the cursor stops on it.
        if (if (item.game != null) item.game !== focusedGame else item !== focusedItem || (item.picture == null && item.pictureOf == null)) return rect
        val since = (System.nanoTime() - focusSince) / 1e9f
        var ta = alpha * ((since - TITLE_DELAY) / 0.35f).coerceIn(0f, 1f)
        if (since < TITLE_DELAY + 0.4f) fading = true // keep redrawing until the fade is done
        // PIC0 carries the game's own logo and blurb; the title steps aside while it is up.
        if (pic0 != null) ta *= 1f - picAlpha
        if (ta <= 0.01f) return rect
        text.textAlign = Paint.Align.LEFT
        text.textSize = 16f
        textAlpha((ta * 255).toInt())
        val tx = rect.right + 14f
        val save = item.game?.save
        if (save == null || save.saveTitle.isEmpty()) {
            c.drawText(ellipsize(item.title, vw - tx - 16f), tx, y + 5.5f, text)
        } else {
            c.drawText(ellipsize(item.title, vw - tx - 16f), tx, y - 4f, text)
            text.textSize = 12.5f
            c.drawText(ellipsize(save.saveTitle, vw - tx - 16f), tx, y + 14f, text)
        }
        return rect
    }

    /** Each icon's visible part, as a share of its picture: its soft drop shadow left out. */
    private val contentCache = java.util.concurrent.ConcurrentHashMap<Bitmap, RectF>()

    private fun content(b: Bitmap): RectF = contentCache.getOrPut(b) {
        val w = b.width; val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) {
            if ((px[y * w + x] ushr 24) < 140) continue
            if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
        }
        if (x1 < 0) RectF(0f, 0f, w.toFloat(), h.toFloat()) else RectF(x0.toFloat(), y0.toFloat(), x1 + 1f, y1 + 1f)
    }

    /**
     * The [drawIcon] size that shows [b]'s visible part as large as fits in [w] × [h]: icons of every
     * shape and padding, built in or from a pack, then cover the same space the PSP's do.
     */
    /**
     * Icons drawn smaller than the rest in a list: small by design, like the PSP's Memory Stick card,
     * about 60% as wide as the other icons, whatever margins their picture has.
     */
    object Natural {
        val icons: MutableSet<Bitmap> = java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(java.util.WeakHashMap()))
    }
    private val naturalIcons get() = Natural.icons

    private fun fitSize(b: Bitmap, w: Float, h: Float): Float {
        val r = content(b)
        return min(w / r.width(), h / r.height()) * max(b.width, b.height)
    }

    /**
     * Draws an icon. [hot] (0 to 1) makes it glow white hot: its face brightens toward white (up to
     * [HOT_WHITE]) and its drop shadow fades away, gone at 1.
     */
    private fun drawIcon(c: Canvas, src: Bitmap, cx: Float, cy: Float, size: Float, alpha: Float, plain: Boolean = false, hot: Float = 0f) {
        if (alpha <= 0f) return
        val b = if (plain) src else metallic(src)
        val scale = size / max(b.width, b.height)
        val w = b.width * scale
        val h = b.height * scale
        val r = RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        val a = alpha.coerceIn(0f, 1f)
        if (hot <= 0.01f || plain) {
            bmpPaint.alpha = (a * 255).toInt()
            c.drawBitmap(b, null, r, bmpPaint)
        } else {
            val l = layers(b)
            val k = hot.coerceIn(0f, 1f)
            // The metal keeps its shading: the drop shadow only lightens a little at the peak.
            bmpPaint.alpha = (a * (1f - 0.35f * k) * 255).toInt()
            c.drawBitmap(l.shadow, null, r, bmpPaint)
            bmpPaint.alpha = (a * 255).toInt()
            c.drawBitmap(l.face, null, r, bmpPaint)
            // A slight glow, not white hot: at the peak the face is lifted a little towards white.
            bmpPaint.alpha = (a * k * HOT_WHITE * 255).toInt()
            c.drawBitmap(l.white, null, r, bmpPaint)
        }
        bmpPaint.alpha = 255
    }

    /** An icon split into its face, its drop shadow, and its face in plain white (for [drawIcon]'s hot). */
    private class IconLayers(val face: Bitmap, val shadow: Bitmap, val white: Bitmap)
    private val layerCache = java.util.concurrent.ConcurrentHashMap<Bitmap, IconLayers>()

    /** The face is the icon's light part; the shadow its dark, see-through rest. */
    private fun layers(b: Bitmap): IconLayers = layerCache.getOrPut(b) {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        val face = IntArray(w * h)
        val shadow = IntArray(w * h)
        val white = IntArray(w * h)
        for (i in px.indices) {
            val p = px[i]
            val a = p ushr 24
            val lum = (0.3f * ((p shr 16) and 255) + 0.59f * ((p shr 8) and 255) + 0.11f * (p and 255)) / 255f
            val t = ((lum - 0.18f) / 0.3f).coerceIn(0f, 1f)
            val fw = t * t * (3f - 2f * t)
            val rgb = p and 0xFFFFFF
            val fa = (a * fw + 0.5f).toInt()
            face[i] = (fa shl 24) or rgb
            shadow[i] = ((a - fa).coerceAtLeast(0) shl 24) or rgb
            white[i] = (fa shl 24) or 0xFFFFFF
        }
        IconLayers(Bitmap.createBitmap(face, w, h, Bitmap.Config.ARGB_8888), Bitmap.createBitmap(shadow, w, h, Bitmap.Config.ARGB_8888),
            Bitmap.createBitmap(white, w, h, Bitmap.Config.ARGB_8888))
    }

    /** The icons the menu shows first: call on the UI thread, then [warm] them (on any thread) before it appears. */
    fun iconsToWarm(): List<Bitmap> =
        (cats.map { it.icon } + cats.flatMap { c -> c.items.take(8).mapNotNull { it.icon } }).distinct()

    /**
     * Builds [b]'s metal finish, outline and glow ahead of time, on any thread: made on the first frame
     * that shows them, a whole menu's worth stalls that frame (about a sixth of a second).
     */
    fun warm(b: Bitmap) {
        try {
            content(b)
            glowMasks.getOrPut(b) { glowImage(b) }
        } catch (e: Exception) {}
    }

    /** The pictures [warm] made for [b], once it has run. */
    fun warmed(b: Bitmap): List<Bitmap> = listOfNotNull(metalCache[b], glowMasks[b])

    // XMB icons have a brushed-metal finish: bright at the top, shading to a cool silver lower down.
    private val metalCache = java.util.concurrent.ConcurrentHashMap<Bitmap, Bitmap>()

    /**
     * Some icon pictures (icon packs especially) have a drop shadow running off their edge, which shows
     * as a straight cut: an edge that only shadow reaches is faded out over a few pixels instead.
     */
    private fun featherCutShadows(b: Bitmap, cv: Canvas) {
        val w = b.width
        val h = b.height
        if (w < 8 || h < 8) return
        val row = IntArray(w)
        val col = IntArray(h)
        fun faint(px: IntArray): Boolean { val m = px.maxOf { it ushr 24 }; return m in 1..110 }
        val band = max(3f, min(w, h) * 0.06f)
        val p = Paint()
        p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
        fun fade(x0: Float, y0: Float, x1: Float, y1: Float, l: Float, t: Float, r: Float, bt: Float) {
            p.shader = LinearGradient(x0, y0, x1, y1, 0x00000000, 0xFF000000.toInt(), Shader.TileMode.CLAMP)
            cv.drawRect(l, t, r, bt, p)
        }
        b.getPixels(col, 0, 1, w - 1, 0, 1, h)
        if (faint(col)) fade(w.toFloat(), 0f, w - band, 0f, w - band, 0f, w.toFloat(), h.toFloat())
        b.getPixels(col, 0, 1, 0, 0, 1, h)
        if (faint(col)) fade(0f, 0f, band, 0f, 0f, 0f, band, h.toFloat())
        b.getPixels(row, 0, w, 0, h - 1, w, 1)
        if (faint(row)) fade(0f, h.toFloat(), 0f, h - band, 0f, h - band, w.toFloat(), h.toFloat())
        b.getPixels(row, 0, w, 0, 0, w, 1)
        if (faint(row)) fade(0f, 0f, 0f, band, 0f, 0f, w.toFloat(), band)
    }

    private fun metallic(src: Bitmap): Bitmap = metalCache.getOrPut(src) {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val cv = Canvas(out)
        featherCutShadows(out, cv)
        val h = out.height.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, h * 0.08f, out.width * 0.25f, h * 0.92f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFF1F3F8.toInt(), 0xFFD3D8E4.toInt(), 0xFFAFB6C9.toInt()),
            floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP)
        // Multiply keeps the icon's own alpha and drop shadow and only shades the white face.
        p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.MULTIPLY)
        cv.drawRect(0f, 0f, out.width.toFloat(), h, p)
        out
    }

    // The selected item's soft halo, gently breathing.
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        maskFilter = android.graphics.BlurMaskFilter(GLOW_BLUR, android.graphics.BlurMaskFilter.Blur.NORMAL)
    }
    private val iconGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        color = Color.WHITE
        maskFilter = android.graphics.BlurMaskFilter(GLOW_BLUR, android.graphics.BlurMaskFilter.Blur.NORMAL)
    }
    private val glowMasks = java.util.concurrent.ConcurrentHashMap<Bitmap, Bitmap>()
    private val cutOut = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT) }
    private val glowBitmaps = HashMap<Any, Bitmap>()
    private val glowDraw = Paint(Paint.FILTER_BITMAP_FLAG)
    private var glowScale = 0f
    private var glowing = false // only the halo is breathing: a lower frame rate is enough
    private var fading = false // a title is fading in

    /**
     * A halo blurred once, at the current screen scale, then drawn as a plain bitmap each frame:
     * blurring on every frame of the breathing animation costs far more GPU time and battery.
     * [w] x [h] is the shape's size in PSP pixels; the bitmap has a [GLOW_PAD] margin on every side.
     */
    private fun glowBitmap(key: Any, w: Float, h: Float, shape: (Canvas, Paint) -> Unit): Bitmap {
        if (glowScale != s) { glowBitmaps.values.forEach { it.recycle() }; glowBitmaps.clear(); glowScale = s }
        return glowBitmaps.getOrPut(key) {
            val b = Bitmap.createBitmap(((w + 2 * GLOW_PAD) * s).toInt().coerceAtLeast(1), ((h + 2 * GLOW_PAD) * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val cv = Canvas(b)
            cv.scale(s, s)
            cv.translate(GLOW_PAD, GLOW_PAD)
            shape(cv, Paint(glowPaint).apply { setAlpha(255) })
            b
        }
    }

    /**
     * The selected icon's pulse, measured from the PSP: a smooth swell from nothing to full and back,
     * every 1.2 seconds.
     */
    private fun pulse(): Float {
        val t = (System.nanoTime() % PULSE_PERIOD_NS) / 1e9f
        return 0.5f - 0.5f * kotlin.math.cos(t * 2f * Math.PI.toFloat() / (PULSE_PERIOD_NS / 1e9f))
    }

    /** A game box's breathing halo: a slow, gentle swell that never fades right out. */
    private fun glowStrength(): Float {
        val t = (System.nanoTime() % GLOW_PERIOD_NS) / 1e9f
        return 0.72f + 0.28f * kotlin.math.sin(t * 2f * Math.PI.toFloat() / (GLOW_PERIOD_NS / 1e9f))
    }

    /** How strongly the halo shows as an item moves into place: eased, so it fades in smoothly. */
    private fun glowIn(f: Float): Float {
        val t = ((f - 0.35f) / 0.65f).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun drawRectGlow(c: Canvas, r: RectF, alpha: Float) {
        if (alpha <= 0.01f) return
        // Drawn for the full-size selected box and scaled with it while it grows.
        val b = glowBitmap(RECT_GLOW, 154f, 90f) { cv, p -> cv.drawRoundRect(RectF(0f, 0f, 154f, 90f), 5f, 5f, p) }
        val k = r.width() / 144f
        val pad = (5f + GLOW_PAD) * k
        glowDraw.alpha = (alpha * glowStrength() * 215).toInt()
        c.drawBitmap(b, null, RectF(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad), glowDraw)
        glowing = true
    }

    /**
     * The icon's outer shape at low resolution, on a [SIL_BORDER]-cell margin: every hole inside it
     * filled (only what light from outside can't reach counts), then grown by [grow] cells.
     */
    private fun silhouette(src: Bitmap, grow: Int): BooleanArray {
        val m = SIL_SIZE
        val n = m + 2 * SIL_BORDER
        val small = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        // The icon's face only: its drop shadow fades as the glow peaks, so it is no part of the shape.
        Canvas(small).drawBitmap(layers(src).face, null, RectF(SIL_BORDER.toFloat(), SIL_BORDER.toFloat(), (SIL_BORDER + m).toFloat(), (SIL_BORDER + m).toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        val px = IntArray(n * n)
        small.getPixels(px, 0, n, 0, 0, n, n)
        small.recycle()
        val solid = BooleanArray(n * n) { (px[it] ushr 24) > 40 }
        // Flood the outside in from the edges; whatever it doesn't reach is inside the outline.
        val outside = BooleanArray(n * n)
        val queue = ArrayDeque<Int>()
        for (i in 0 until n) for (j in intArrayOf(i, (n - 1) * n + i, i * n, i * n + n - 1)) {
            if (!solid[j] && !outside[j]) { outside[j] = true; queue.add(j) }
        }
        while (queue.isNotEmpty()) {
            val j = queue.removeFirst()
            val x = j % n; val y = j / n
            for ((dx, dy) in DIRS) {
                val nx = x + dx; val ny = y + dy
                if (nx !in 0 until n || ny !in 0 until n) continue
                val k = ny * n + nx
                if (!solid[k] && !outside[k]) { outside[k] = true; queue.add(k) }
            }
        }
        var inside = BooleanArray(n * n) { !outside[it] }
        repeat(grow) {
            val was = inside
            inside = BooleanArray(n * n) { j ->
                if (was[j]) return@BooleanArray true
                val x = j % n; val y = j / n
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx; val ny = y + dy
                    if (nx in 0 until n && ny in 0 until n && was[ny * n + nx]) return@BooleanArray true
                }
                false
            }
        }
        return inside
    }

    /** Which cells of [silhouette]'s grid the icon's face itself covers (no hole filled). */
    private fun solidCells(src: Bitmap): BooleanArray {
        val m = SIL_SIZE
        val n = m + 2 * SIL_BORDER
        val small = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        Canvas(small).drawBitmap(layers(src).face, null, RectF(SIL_BORDER.toFloat(), SIL_BORDER.toFloat(), (SIL_BORDER + m).toFloat(), (SIL_BORDER + m).toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        val px = IntArray(n * n)
        small.getPixels(px, 0, n, 0, 0, n, n)
        small.recycle()
        return BooleanArray(n * n) { (px[it] ushr 24) > 40 }
    }

    /**
     * The glow image for [src], as measured on the PSP (PPSSPP, at the height of the pulse): the icon is
     * the light, and its glow hugs every edge of it, brightest (0.47) a little way off (an eighth of the
     * icon's radius) and halving every fifth of the radius, gone about one radius away. Holes in it
     * (the middle of the Memory Stick) are lit the same way from their own edges, so a large one fades
     * to nothing in the middle, just as the outside does. It covers the icon plus a [SIL_BORDER]-cell
     * margin; the icon itself is cut out.
     */
    private fun glowImage(src: Bitmap): Bitmap {
        val n = SIL_SIZE + 2 * SIL_BORDER
        val inside = silhouette(src, 0)
        var area = 0
        for (v in inside) if (v) area++
        val radius = sqrt(area / Math.PI.toFloat()).coerceAtLeast(4f)
        val solid = solidCells(src)
        // The icon's edge cells, outer and inner, for each other cell's distance from it.
        val edge = ArrayList<Int>()
        for (j in 0 until n * n) {
            if (!solid[j]) continue
            val x = j % n; val y = j / n
            if (DIRS.any { (dx, dy) -> val nx = x + dx; val ny = y + dy; nx !in 0 until n || ny !in 0 until n || !solid[ny * n + nx] }) edge.add(j)
        }
        val px = IntArray(n * n) { j ->
            // On the icon itself (cut out below): the glow's edge brightness, so no seam shows.
            val v = if (solid[j] || edge.isEmpty()) 0.376f else {
                val x = j % n; val y = j / n
                var best = Float.MAX_VALUE
                for (e in edge) { val dx = (e % n - x).toFloat(); val dy = (e / n - y).toFloat(); best = min(best, dx * dx + dy * dy) }
                val d = (sqrt(best) - 0.5f) / radius // away from the icon's edge, in radii
                val peak = 0.13f
                if (d < peak) 0.47f * (0.8f + 0.2f * (d / peak).coerceAtLeast(0f)) else 0.47f * exp(-(d - peak) / 0.32f)
            }
            ((v.coerceIn(0f, 1f) * 255).toInt() shl 24) or 0xFFFFFF
        }
        // Softened over a few cells (about 3% of the icon), so the glow rounds off the icon's sharp
        // corners, outside and in its holes, and no step of the grid shows once it is stretched.
        var vals = FloatArray(n * n) { (px[it] ushr 24) / 255f }
        repeat(3) {
            for (horizontal in booleanArrayOf(true, false)) {
                val src2 = vals
                vals = FloatArray(n * n) { j ->
                    val x = j % n; val y = j / n
                    var sum = 0f; var cnt = 0
                    for (o in -2..2) {
                        val xx = if (horizontal) x + o else x; val yy = if (horizontal) y else y + o
                        if (xx in 0 until n && yy in 0 until n) { sum += src2[yy * n + xx]; cnt++ }
                    }
                    sum / cnt
                }
            }
        }
        for (j in px.indices) px[j] = ((vals[j].coerceIn(0f, 1f) * 255).toInt() shl 24) or 0xFFFFFF
        val field = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
        val size = 420 // smooth on any screen, at the memory of the old 40-cell field
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        cv.drawBitmap(field, null, RectF(0f, 0f, size.toFloat(), size.toFloat()), smooth)
        field.recycle()
        // As on the PSP the glow shows through the icon's holes; only the icon itself is cut out.
        val cell = size.toFloat() / n
        val iconRect = RectF(SIL_BORDER * cell, SIL_BORDER * cell, (SIL_BORDER + SIL_SIZE) * cell, (SIL_BORDER + SIL_SIZE) * cell)
        // The icon's soft edge too, so no thin line of light is left along it. Only its face: its drop
        // shadow fades as the glow peaks, and the glow shows where it was.
        val a = layers(src).face.extractAlpha()
        cv.drawBitmap(a, null, iconRect, Paint(cutOut).apply { isFilterBitmap = true })
        a.recycle()
        return out
    }

    /** The PSP's glow: a soft bloom behind the selected icon, gently breathing. */
    private fun drawIconGlow(c: Canvas, src: Bitmap, cx: Float, cy: Float, size: Float, alpha: Float) {
        if (alpha <= 0.01f) return
        val b = glowMasks.getOrPut(src) { glowImage(src) }
        // The icon is drawn [size] across at its longer side; the glow covers that plus its margin.
        val k = size / max(src.width, src.height)
        val span = (SIL_SIZE + 2f * SIL_BORDER) / SIL_SIZE
        val w = src.width * k * span
        val h = src.height * k * span
        glowDraw.alpha = (alpha * pulse() * 255).toInt()
        c.drawBitmap(b, null, RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), glowDraw)
        glowing = true
    }

    /** A small rounded colour square with a thin light rim, centred on ([cx], [cy]). */
    private fun drawSwatch(c: Canvas, color: Int, cx: Float, cy: Float, alpha: Float) {
        val r = RectF(cx - 5f, cy - 5f, cx + 5f, cy + 5f)
        fill.color = color
        fill.alpha = (alpha * 255).toInt()
        c.drawRoundRect(r, 1.5f, 1.5f, fill)
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 0.8f
        fill.color = Color.WHITE
        fill.alpha = (alpha * 200).toInt()
        c.drawRoundRect(r, 1.5f, 1.5f, fill)
        fill.style = Paint.Style.FILL
    }

    /** The PSP's "△ Options" hint, shown while the selected entry has an options menu. */
    private fun drawOptionsHint(c: Canvas) {
        val item = items().getOrNull(selectedIndex()) ?: return
        val has = item.game != null || item.choices != null || item.options != null
        val a = (if (has && popup == null && dialog == null && reorder == null) 1f else 0f) * menuAlpha
        if (a <= 0f) return
        text.textSize = 11f
        text.textAlign = Paint.Align.LEFT
        // Always in the built-in lettering: a font the player picks may have no △.
        val chosen = text.typeface
        text.typeface = font
        val label = "\u25B3 Options"
        val tw = text.measureText(label)
        val r = RectF(vw - tw - 26f, SCREEN_H - 30f, vw - 10f, SCREEN_H - 12f)
        fill.color = Color.BLACK
        fill.alpha = (a * 0x99).toInt()
        c.drawRoundRect(r, 4f, 4f, fill)
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 0.7f
        fill.color = Color.WHITE
        fill.alpha = (a * 90).toInt()
        c.drawRoundRect(r, 4f, 4f, fill)
        fill.style = Paint.Style.FILL
        textAlpha((a * 255).toInt())
        c.drawText(label, r.left + 8f, r.bottom - 5f, text)
        text.typeface = chosen
    }

    private fun drawClock(c: Canvas) {
        val now = Date()
        val str = (if (clock24) clockFmt24 else clockFmt12).format(now)
        text.textSize = 14.5f
        text.textAlign = Paint.Align.RIGHT
        textAlpha(255)
        val level = batteryLevel()
        // Battery, PSP style: an outlined cell with up to three bars, its tip on the left. Proportions as
        // measured in PPSSPP: the body 1.73 times as wide as tall, the bars evenly spaced inside it with
        // equal gaps at both ends, the tip and bars centred on its middle.
        val bx = vw - 24.4f
        val right = bx - 12f
        // Fast charging puts a small lightning bolt between the clock and the battery.
        c.drawText(str, if (fastCharging) right - 10f else right, 17.2f, text)
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 1.1f
        fill.color = Color.WHITE
        fill.setShadowLayer(2f, 0f, 0.5f, 0x88000000.toInt())
        val bw = 19.4f
        c.drawRoundRect(RectF(bx, 6.4f, bx + bw, 17.6f), 1.2f, 1.2f, fill)
        fill.style = Paint.Style.FILL
        c.drawRect(bx - 2.6f, 9.9f, bx, 14.1f, fill)
        val bars = when {
            // Charging: the bars fill up one by one and start over, as on the PSP.
            charging -> ((System.nanoTime() / CHARGE_STEP_NS) % 4).toInt()
            level > 66 -> 3
            level > 33 -> 2
            level > 10 -> 1
            else -> 0
        }
        // The bars fill from the right, away from the tip.
        val inner = bw - 1.1f
        val barW = 2.6f
        val gap = (inner - 3 * barW) / 4
        for (i in 0 until bars) {
            val r = bx + 0.55f + inner - gap - i * (barW + gap)
            c.drawRect(r - barW, 9.65f, r, 14.35f, fill)
        }
        if (fastCharging) drawBolt(c, bx - 9f, 12f)
        fill.clearShadowLayer()
    }

    private val bolt = android.graphics.Path()

    /** A small lightning bolt centred on ([cx], [cy]). */
    private fun drawBolt(c: Canvas, cx: Float, cy: Float) {
        bolt.reset()
        bolt.moveTo(cx + 1.2f, cy - 6f)
        bolt.lineTo(cx - 3f, cy + 0.8f)
        bolt.lineTo(cx - 0.2f, cy + 0.8f)
        bolt.lineTo(cx - 1.2f, cy + 6f)
        bolt.lineTo(cx + 3f, cy - 0.8f)
        bolt.lineTo(cx + 0.2f, cy - 0.8f)
        bolt.close()
        c.drawPath(bolt, fill)
    }

    private var batteryCache = 100
    private var batteryReadAt = 0L
    private var charging = false // plugged in and not yet full
    private var fastCharging = false

    private fun batteryLevel(): Int {
        val t = System.currentTimeMillis()
        if (t - batteryReadAt > BATTERY_POLL_MS) {
            batteryReadAt = t
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let {
                val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val sc = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (l >= 0) batteryCache = l * 100 / max(1, sc)
                val plugged = it.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                val status = it.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
                charging = plugged && status != BatteryManager.BATTERY_STATUS_FULL && batteryCache < 100
                // Once seen, the bolt stays until the charger comes out: the measured current dips
                // and the rated power isn't in every broadcast, so a fresh reading can miss it.
                fastCharging = charging && (fastCharging || isFastCharging(it))
            }
        }
        return batteryCache
    }

    /**
     * Fast charging, judged from the charger's rated power where the device reports it (most do, in
     * the battery broadcast), otherwise from the current actually flowing into the battery.
     */
    private fun isFastCharging(battery: Intent): Boolean {
        val maxMicroAmps = battery.getIntExtra("max_charging_current", 0).toLong()
        val maxMicroVolts = battery.getIntExtra("max_charging_voltage", 0).toLong()
        if (maxMicroAmps > 0 && maxMicroVolts > 0) {
            val watts = maxMicroAmps * maxMicroVolts / 1e12
            return watts >= FAST_CHARGE_WATTS
        }
        val manager = context.getSystemService(BatteryManager::class.java) ?: return false
        var now = abs(manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW).toLong())
        if (now in 1 until 20_000) now *= 1000 // some devices report mA instead of µA
        return now >= FAST_CHARGE_MICROAMPS
    }

    private var detailFor: Any? = null
    private var detailSince = 0L

    /** A focused item's detail line; too long to fit, it scrolls through like a long option name. */
    private fun drawDetail(c: Canvas, item: XItem, s: String, x: Float, baseline: Float, room: Float) {
        val full = text.measureText(s)
        if (full <= room) { c.drawText(s, x, baseline, text); return }
        if (detailFor !== item) { detailFor = item; detailSince = System.nanoTime() }
        val t = (System.nanoTime() - detailSince) / 1e9f
        val travel = full - room
        val run = travel / MARQUEE_SPEED
        val phase = t % (MARQUEE_WAIT * 2 + run)
        val off = when {
            phase < MARQUEE_WAIT -> 0f
            phase < MARQUEE_WAIT + run -> (phase - MARQUEE_WAIT) * MARQUEE_SPEED
            else -> travel
        }
        c.save()
        c.clipRect(x, baseline - 12f, x + room, baseline + 5f)
        c.drawText(s, x - off, baseline, text)
        c.restore()
        marquee = true
    }

    private var marqueeRow = -1
    private var marqueeFor: Any? = null
    private var marqueeSince = 0L
    private var marquee = false // a long option name is scrolling

    private fun drawPopup(c: Canvas) {
        val p = popup
        val a = popupAnim
        if (popupColours) { drawColourPanel(c, p, a); return }
        val left = vw - POPUP_W * a
        // Eased, not linear: a straight ramp ends in a visible edge where it meets the solid dark.
        fill.color = Color.WHITE // full alpha: the paint's alpha would thin the shade
        fill.shader = LinearGradient(left - 24f, 0f, left + 56f, 0f, EDGE_COLORS, EDGE_STOPS, Shader.TileMode.CLAMP)
        c.drawRect(left - 24f, 0f, vw, SCREEN_H, fill)
        fill.shader = null
        if (p == null) return
        val top = popupTop(p)
        for (i in p.entries.indices) {
            val y = top + i * POPUP_ROW
            if (y < 6f || y > SCREEN_H - 2f) continue
            if (i == p.sel) drawSelBar(c, left + 4f, y, a)
            text.textAlign = Paint.Align.LEFT
            text.textSize = 13f
            val rowAlpha = (if (i == p.sel) 1f else 0.7f) * a
            var tx = left + 34f
            p.swatches?.getOrNull(i)?.let { drawSwatch(c, it, tx + 5f, y + 0.5f, rowAlpha); tx += 16f }
            textAlpha((rowAlpha * 255).toInt())
            val room = vw - tx - 16f
            val full = text.measureText(p.entries[i])
            if (i == p.sel && full > room) {
                if (marqueeRow != i || marqueeFor !== p) { marqueeRow = i; marqueeFor = p; marqueeSince = System.nanoTime() }
                val t = (System.nanoTime() - marqueeSince) / 1e9f
                val travel = full - room
                val run = travel / MARQUEE_SPEED
                // Rest, scroll to the end, rest, jump back.
                val phase = t % (MARQUEE_WAIT * 2 + run)
                val off = when {
                    phase < MARQUEE_WAIT -> 0f
                    phase < MARQUEE_WAIT + run -> (phase - MARQUEE_WAIT) * MARQUEE_SPEED
                    else -> travel
                }
                c.save()
                c.clipRect(tx, y - 12f, tx + room, y + 12f)
                c.drawText(p.entries[i], tx - off, y + 5f, text)
                c.restore()
                marquee = true
            } else {
                c.drawText(ellipsize(p.entries[i], room), tx, y + 5f, text)
            }
            if (i == p.checked) {
                fill.color = Color.WHITE
                fill.alpha = (a * 255).toInt()
                c.drawCircle(left + 24f, y, 2.5f, fill)
            }
        }
    }

    /**
     * The PSP's colour picker: a shaded column down the right with a square of each colour (and rows
     * of text for the others), the chosen row lit by a soft bar; arrows show there are more above or below.
     */
    private fun drawColourPanel(c: Canvas, p: Popup?, a: Float) {
        val left = vw - COLOUR_W * a
        // The very same shade as every other options panel, as wide and fading in from the right;
        // the colours sit in a column at its right edge.
        val shade = vw - POPUP_W * a
        fill.color = Color.WHITE
        fill.shader = LinearGradient(shade - 24f, 0f, shade + 56f, 0f, EDGE_COLORS, EDGE_STOPS, Shader.TileMode.CLAMP)
        c.drawRect(shade - 24f, 0f, vw, SCREEN_H, fill)
        fill.shader = null
        val cs = p?.colours ?: return
        val x0 = left + 5f
        for (i in p.entries.indices) {
            val y = COLOUR_Y0 + (i - p.topAnim) * COLOUR_ROW
            if (y < COLOUR_TOP - 8f || y > COLOUR_BOTTOM + 8f) continue
            // Rows passing under the arrows fade out.
            val ra = a * ((y - (COLOUR_TOP - 8f)) / 8f).coerceIn(0f, 1f) * (((COLOUR_BOTTOM + 8f) - y) / 8f).coerceIn(0f, 1f)
            if (i == p.sel) drawSelBar(c, left, y, ra)
            val sw = cs(i)
            if (sw != null) {
                val r = RectF(x0, y - 6.25f, x0 + 12.5f, y + 6.25f)
                fill.color = Color.BLACK
                fill.alpha = (ra * 0x55).toInt()
                c.drawRect(r.left + 1.4f, r.top + 1.6f, r.right + 1.4f, r.bottom + 1.6f, fill)
                fill.shader = LinearGradient(r.left, r.bottom, r.right, r.top, sw[0], sw[1], Shader.TileMode.CLAMP)
                fill.alpha = (ra * 255).toInt()
                c.drawRect(r, fill)
                fill.shader = null
            } else {
                text.textAlign = Paint.Align.LEFT
                text.textSize = 13f
                textAlpha((ra * 255).toInt())
                c.drawText(ellipsize(p.entries[i], COLOUR_W - 10f), x0, y + 4.5f, text)
            }
        }
        fill.color = Color.WHITE
        fill.alpha = (a * 230).toInt()
        val ax = x0 + 6.25f
        if (COLOUR_Y0 - p.topAnim * COLOUR_ROW < COLOUR_TOP - 1f) {
            arrow.reset(); arrow.moveTo(ax - 3.5f, 6.5f); arrow.lineTo(ax + 3.5f, 6.5f); arrow.lineTo(ax, 2.5f); arrow.close()
            c.drawPath(arrow, fill)
        }
        if (COLOUR_Y0 + (p.entries.size - 1 - p.topAnim) * COLOUR_ROW > COLOUR_BOTTOM + 1f) {
            arrow.reset(); arrow.moveTo(ax - 3.5f, SCREEN_H - 6.5f); arrow.lineTo(ax + 3.5f, SCREEN_H - 6.5f); arrow.lineTo(ax, SCREEN_H - 2.5f); arrow.close()
            c.drawPath(arrow, fill)
        }
    }

    /**
     * The chosen row's bar, as on the PSP (measured frame by frame in PPSSPP): a glassy white band, bright
     * at its rims and faint in its middle, that keeps fading in and right out again in step, evenly both
     * ways, every [PULSE_PERIOD_NS]. Every options panel uses it.
     */
    private fun drawSelBar(c: Canvas, left: Float, y: Float, a: Float) {
        marquee = true // the blink runs at the full frame rate
        val phase = (System.nanoTime() % PULSE_PERIOD_NS).toFloat() / PULSE_PERIOD_NS
        val k = a * (1f - abs(2f * phase - 1f))
        if (k <= 0f) return
        val top = y - 8f
        val bottom = y + 8f
        fill.color = Color.WHITE
        fill.shader = LinearGradient(0f, top, 0f, bottom, IntArray(SEL_BAR.size) { argbWhite(SEL_BAR[it] * k) }, SEL_BAR_STOPS, Shader.TileMode.CLAMP)
        c.drawRect(left, top, vw, bottom, fill)
        // Its two ends are bright too, and fade inwards.
        for (right in 0..1) {
            val x = if (right == 1) vw else left
            val inward = if (right == 1) -SEL_END_W else SEL_END_W
            fill.shader = LinearGradient(x, 0f, x + inward, 0f, IntArray(SEL_END.size) { argbWhite(SEL_END[it] * k) }, SEL_END_STOPS, Shader.TileMode.CLAMP)
            c.drawRect(min(x, x + inward).coerceAtLeast(left), top, max(x, x + inward), bottom, fill)
        }
        fill.shader = null
    }

    private fun argbWhite(a: Float) = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or 0xFFFFFF
    private fun argbBlack(a: Float) = (a.coerceIn(0f, 1f) * 255).toInt() shl 24

    private fun drawDialog(c: Canvas) {
        val d = dialog
        val a = dialogAnim
        fill.color = Color.BLACK
        // Sliders sit where menu text is, so the menu behind them is dimmed further.
        fill.alpha = (a * (if (d != null && d.sliders.isNotEmpty()) 215 else 150)).toInt()
        c.drawRect(0f, 0f, vw, SCREEN_H, fill)
        fill.color = Color.WHITE
        fill.alpha = (a * 200).toInt()
        c.drawRect(0f, 60f, vw, 61f, fill)
        c.drawRect(0f, 211f, vw, 212f, fill)
        if (d == null) return
        text.textAlign = Paint.Align.CENTER
        text.textSize = 13f
        textAlpha((a * 255).toInt())
        val lines = wrap(d.message, min(vw - 80f, 420f))
        val top = if (d.sliders.isNotEmpty()) 88f - (lines.size - 1) * 9f
            else 128f - (lines.size - 1) * 9f - (if (d.buttons.isEmpty()) 0f else 12f)
        lines.forEachIndexed { i, l -> c.drawText(l, vw / 2, top + i * 18f, text) }
        drawSliders(c, d, a)
        d.hit.clear()
        val bw = 90f
        val total = d.buttons.size * bw + (d.buttons.size - 1) * 16f
        var bx = vw / 2 - total / 2
        for ((i, label) in d.buttons.withIndex()) {
            val r = RectF(bx, 168f, bx + bw, 192f)
            d.hit += r
            val on = i == d.sel && d.onButtons
            fill.color = if (on) 0x55FFFFFF else 0x22FFFFFF
            c.drawRoundRect(r, 4f, 4f, fill)
            textAlpha(((if (on) 1f else 0.75f) * a * 255).toInt())
            c.drawText(label, r.centerX(), r.centerY() + 4.5f, text)
            bx += bw + 16f
        }
    }

    /** The dialog's sliders: a label, then a thin bar in its colours with a round knob; the focused one lit. */
    private fun drawSliders(c: Canvas, d: Dialog, a: Float) {
        d.bars.clear()
        if (d.sliders.isEmpty()) return
        val w = min(vw - 200f, 300f)
        val left = vw / 2 - w / 2 + 36f
        val right = left + w
        // Two sliders sit well apart between the title and the buttons, so a finger on one never
        // catches the other; three (Volume) a little closer.
        val first = if (d.sliders.size <= 2) 110f else 106f
        val gap = if (d.sliders.size <= 2) 34f else 21f
        d.reach = min(14f, gap / 2f - 2f)
        d.sliders.forEachIndexed { i, sl ->
            val y = first + i * gap
            val focused = d.row == i
            text.textAlign = Paint.Align.RIGHT
            text.textSize = 12f
            textAlpha(((if (focused) 1f else 0.6f) * a * 255).toInt())
            c.drawText(sl.label, left - 14f, y + 4.5f, text)
            val bar = RectF(left, y - 3f, right, y + 3f)
            d.bars += bar
            // The bar, in small steps of its gradient.
            val steps = 48
            val sw = bar.width() / steps
            for (k in 0 until steps) {
                fill.color = sl.gradient((k + 0.5f) / steps)
                fill.alpha = (a * 255).toInt()
                c.drawRect(bar.left + k * sw, bar.top, bar.left + (k + 1) * sw + 0.6f, bar.bottom, fill)
            }
            fill.color = Color.WHITE
            fill.alpha = ((if (focused) 0.9f else 0.35f) * a * 255).toInt()
            stroke.color = Color.WHITE
            stroke.strokeWidth = 1f
            stroke.alpha = fill.alpha
            c.drawRoundRect(bar, 3f, 3f, stroke)
            val kx = bar.left + sl.value * bar.width()
            fill.color = sl.gradient(sl.value)
            fill.alpha = (a * 255).toInt()
            c.drawCircle(kx, y, if (focused) 8f else 6.5f, fill)
            stroke.alpha = ((if (focused) 1f else 0.6f) * a * 255).toInt()
            stroke.strokeWidth = if (focused) 2f else 1.5f
            c.drawCircle(kx, y, if (focused) 8f else 6.5f, stroke)
        }
        text.textAlign = Paint.Align.CENTER
        text.textSize = 13f
    }

    /**
     * Tells the host where the selected game's ICON0 is, so the ICON1 movie can cover it, and goes on
     * telling it as the box moves away (the movie fading, carried along with it) until it's gone.
     */
    private fun reportIconRect() {
        val sb = sub
        val still = sb != null && sb.level.gameList && depth == 1f && sb.anim == sb.sel.toFloat() && popup == null && dialog == null &&
            reorder == null && menuAlpha == 1f
        // Resting on a game: its movie may play. Moving: the last one's box is followed until it's gone.
        if (still) { movieItem = sb!!.level.items().getOrNull(sb.sel); movieItemRect = selItemRect }
        val rect = movieItemRect
        if (rect == null) movieItem = null
        if (rect != lastIconRect || still != lastIconStill) {
            lastIconRect = rect
            lastIconStill = still
            host.onIconRect(rect, still && rect != null)
        }
        movieItemRect = null // found afresh as the next frame draws it
        selItemRect = null
    }

    // ---------------------------------------------------------------- helpers

    private fun gameIcon(g: Game): Bitmap? {
        if (iconCache.containsKey(g.id)) return iconCache[g.id]
        iconCache[g.id] = null
        decoder.execute {
            val b = g.icon0?.let { BitmapFactory.decodeFile(it.path) }?.let { tile(it) }
            post {
                iconCache[g.id] = b
                invalidate()
            }
        }
        return null
    }

    /**
     * A picture of another shape made into a 144×80 icon without cutting anything off: the whole picture,
     * as large as fits, over a soft blurred copy of itself that fills the rest. PSP icons pass through.
     */
    private fun tile(src: Bitmap): Bitmap {
        val aspect = ICON_W / ICON_H
        if (abs(src.width.toFloat() / src.height / aspect - 1f) < 0.02f) return src
        val h = min(src.height, 360)
        val w = (h * aspect).toInt()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        // Blur by shrinking to a few pixels and stretching back; darkened so the picture stands out.
        cropTo(src, aspect)?.let { r ->
            val small = Bitmap.createBitmap(24, (24 / aspect).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            Canvas(small).drawBitmap(src, r, Rect(0, 0, small.width, small.height), p)
            c.drawBitmap(small, null, Rect(0, 0, w, h), p)
            small.recycle()
            c.drawColor(0x66000000)
        }
        val k = min(w.toFloat() / src.width, h.toFloat() / src.height)
        val dw = src.width * k
        val dh = src.height * k
        c.drawBitmap(src, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), p)
        return out
    }

    private fun ellipsize(s: String, maxW: Float): String {
        if (text.measureText(s) <= maxW) return s
        var end = s.length
        while (end > 1 && text.measureText(s, 0, end) + text.measureText("…") > maxW) end--
        return s.substring(0, end) + "…"
    }

    private fun wrap(msg: String, maxW: Float): List<String> {
        val out = ArrayList<String>()
        for (para in msg.split('\n')) {
            var line = ""
            for (word in para.split(' ')) {
                val t = if (line.isEmpty()) word else "$line $word"
                if (text.measureText(t) > maxW && line.isNotEmpty()) { out += line; line = word } else line = t
            }
            out += line
        }
        return out
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** Sets text opacity; the drop shadow fades with it so faded labels leave no ghost behind. */
    private fun textAlpha(a: Int) {
        val c = a.coerceIn(0, 255)
        text.alpha = c
        text.setShadowLayer(2.5f, 0f, 0.8f, Color.argb(c * 0x99 / 255, 0, 0, 0))
    }

    companion object {
        const val SCREEN_H = 272f
        // Measured from a real PSP screen (480x272).
        const val CAT_Y = 72f
        const val SEL_Y = 136f
        const val CAT_SP = 86f
        const val PARENT_X = 49f // where the parent column sits while a list is open
        const val SUB_LEFT = 24f // left edge of a sub level's game icons
        const val SUB_ITEM_X = 130f // centre of a sub level's item icons
        const val POPUP_W = 170f
        private const val ICON_W = 144f
        private const val ICON_H = 80f
        /** How long a long option name rests before scrolling, and how fast it scrolls (units per second). */
        private const val MARQUEE_WAIT = 0.9f
        private const val MARQUEE_SPEED = 28f
        private val EDGE_STOPS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        private val EDGE_COLORS = intArrayOf(0x00000000, 0x0E000000, 0x48000000, 0x8E000000.toInt(), 0xB0000000.toInt())
        const val POPUP_ROW = 26f
        private val SEL_BAR = floatArrayOf(0.60f, 0.60f, 0.50f, 0.41f, 0.34f, 0.27f, 0.22f, 0.22f, 0.27f, 0.34f, 0.41f, 0.50f, 0.60f, 0.60f)
        private val SEL_BAR_STOPS = floatArrayOf(0f, 0.09f, 0.156f, 0.22f, 0.28f, 0.345f, 0.47f, 0.53f, 0.655f, 0.72f, 0.78f, 0.844f, 0.91f, 1f)
        private const val SEL_END_W = 90f
        private val SEL_END = floatArrayOf(0.48f, 0.45f, 0.37f, 0.28f, 0.22f, 0.14f, 0.08f, 0f)
        private val SEL_END_STOPS = floatArrayOf(0f, 0.017f, 0.035f, 0.06f, 0.13f, 0.27f, 0.45f, 1f)
        // The PSP's colour picker, measured from its screen: a 120-wide column, rows 18 apart, the
        // first row at 117 with the list at its top, and rows shown between 15 and 256.
        const val COLOUR_W = 120f
        const val COLOUR_ROW = 18f
        const val COLOUR_Y0 = 117f
        const val COLOUR_TOP = 15f
        const val COLOUR_BOTTOM = 256f
        const val TITLE_DELAY = 1f // seconds on a game before its title fades in
        const val GLOW_PERIOD_NS = 1_700_000_000L
        const val PULSE_PERIOD_NS = 1_200_000_000L
        const val GLOW_FRAME_MS = 22L
        const val GLOW_BLUR = 12f
        /** The reorder spring's angular frequency: about a quarter second to settle. */
        private const val SPRING_W = 17f
        /** How far toward white a selected icon's face glows at the height of the pulse. */
        const val HOT_WHITE = 0.16f
        const val SIL_SIZE = 80
        const val SIL_BORDER = 44
        private val DIRS = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        const val CHARGE_STEP_NS = 600_000_000L // one more bar every 0.6 s while charging
        const val CHARGE_FRAME_MS = 150L
        const val BATTERY_POLL_MS = 5_000L
        const val FAST_CHARGE_WATTS = 15.0
        const val FAST_CHARGE_MICROAMPS = 1_500_000L
        const val GLOW_PAD = 36f // three blur radii: room for the halo to fade out
        private val RECT_GLOW = Any()
    }
}
