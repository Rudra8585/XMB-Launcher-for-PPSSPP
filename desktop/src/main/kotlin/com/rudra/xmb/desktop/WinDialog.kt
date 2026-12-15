package com.rudra.xmb.desktop

import java.io.File
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.invoke.MethodHandle

/**
 * Windows' own file and folder picker (the Explorer-style one, with Quick Access, search, previews and
 * the folder last used), called through Java's foreign function API: no library, as with the sound
 * decoder. Runs on a thread of its own, in the single-threaded COM apartment the dialog needs.
 */
object WinDialog {
    /** Thrown when the dialog itself can't be shown (not when it is cancelled). */
    class Unavailable : Exception()

    private val arena = Arena.global()
    private val linker = Linker.nativeLinker()
    private val ole32 by lazy { SymbolLookup.libraryLookup("ole32", arena) }
    private val user32 by lazy { SymbolLookup.libraryLookup("user32", arena) }
    private fun fn(lib: SymbolLookup, name: String, d: FunctionDescriptor): MethodHandle = linker.downcallHandle(lib.find(name).orElseThrow(), d)
    private val coInitializeEx by lazy { fn(ole32, "CoInitializeEx", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT)) }
    private val coUninitialize by lazy { fn(ole32, "CoUninitialize", FunctionDescriptor.ofVoid()) }
    private val coCreateInstance by lazy { fn(ole32, "CoCreateInstance", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS)) }
    private val coTaskMemFree by lazy { fn(ole32, "CoTaskMemFree", FunctionDescriptor.ofVoid(ADDRESS)) }
    private val findWindowW by lazy { fn(user32, "FindWindowW", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS)) }
    private val postMessageW by lazy { fn(user32, "PostMessageW", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS)) }

    /**
     * Test mode (XMB_SCRIPT with XMB_DIALOG_CLOSE): reports whether the dialog titled [title] opened,
     * then closes it, so a test needs no one at the keyboard.
     */
    private fun closeForTest(title: String) {
        if (System.getenv("XMB_SCRIPT") == null || System.getenv("XMB_DIALOG_CLOSE") == null) return
        Thread({
            Arena.ofConfined().use { a ->
                repeat(50) {
                    Thread.sleep(100)
                    val w = findWindowW.invokeWithArguments(wide(a, "#32770"), wide(a, title)) as MemorySegment
                    if (w.address() != 0L) {
                        System.err.println("File dialog shown: $title")
                        Thread.sleep(1500)
                        postMessageW.invokeWithArguments(w, 0x0010 /* WM_CLOSE */, MemorySegment.NULL, MemorySegment.NULL)
                        return@use
                    }
                }
                System.err.println("File dialog not found: $title")
            }
        }, "dialog-test").apply { isDaemon = true }.start()
    }

    // {DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7} and {D57C7288-D4AD-4768-BE02-9D969532D960}
    private val CLSID_FILE_OPEN_DIALOG = guid(0xDC1C5A9C.toInt(), 0xE88A, 0x4DDE, byteArrayOf(0xA5.toByte(), 0xA1.toByte(), 0x60, 0xF8.toByte(), 0x2A, 0x20, 0xAE.toByte(), 0xF7.toByte()))
    private val IID_FILE_OPEN_DIALOG = guid(0xD57C7288.toInt(), 0xD4AD, 0x4768, byteArrayOf(0xBE.toByte(), 0x02, 0x9D.toByte(), 0x96.toByte(), 0x95.toByte(), 0x32, 0xD9.toByte(), 0x60))

    private const val CLSCTX_INPROC_SERVER = 1
    private const val COINIT_APARTMENTTHREADED = 2
    private const val FOS_PICKFOLDERS = 0x20
    private const val FOS_FORCEFILESYSTEM = 0x40
    private const val FOS_PATHMUSTEXIST = 0x800
    private const val FOS_FILEMUSTEXIST = 0x1000
    private const val SIGDN_FILESYSPATH = 0x80058000.toInt()
    private const val HRESULT_CANCELLED = 0x800704C7.toInt()

    // IFileOpenDialog's methods, in vtable order (IUnknown 0-2, IModalWindow.Show 3, then IFileDialog).
    private const val RELEASE = 2
    private const val SHOW = 3
    private const val SET_FILE_TYPES = 4
    private const val SET_OPTIONS = 9
    private const val GET_OPTIONS = 10
    private const val SET_TITLE = 17
    private const val SET_OK_LABEL = 18
    private const val GET_RESULT = 20
    private const val ITEM_GET_DISPLAY_NAME = 5 // IShellItem

    private fun guid(d1: Int, d2: Int, d3: Int, d4: ByteArray): MemorySegment = arena.allocate(16).apply {
        set(JAVA_INT, 0, d1)
        set(ValueLayout.JAVA_SHORT, 4, d2.toShort())
        set(ValueLayout.JAVA_SHORT, 6, d3.toShort())
        for (i in 0 until 8) set(ValueLayout.JAVA_BYTE, 8L + i, d4[i])
    }

    private fun wide(a: Arena, s: String): MemorySegment {
        val str = s + "\u0000"
        val m = a.allocate(str.length * 2L)
        str.forEachIndexed { i, ch -> m.set(ValueLayout.JAVA_CHAR, i * 2L, ch) }
        return m
    }

    private fun readWide(p: MemorySegment): String {
        val m = p.reinterpret(Int.MAX_VALUE.toLong())
        val b = StringBuilder()
        var i = 0L
        while (true) {
            val ch = m.get(ValueLayout.JAVA_CHAR, i)
            if (ch == '\u0000') break
            b.append(ch); i += 2
        }
        return b.toString()
    }

    private fun call(obj: MemorySegment, index: Int, desc: FunctionDescriptor, vararg args: Any): Any {
        val vtbl = obj.reinterpret(8).get(ADDRESS, 0).reinterpret(8L * 32)
        val f = vtbl.getAtIndex(ADDRESS, index.toLong())
        return linker.downcallHandle(f, desc).invokeWithArguments(*args)
    }

    private fun release(obj: MemorySegment) {
        call(obj, RELEASE, FunctionDescriptor.of(JAVA_INT, ADDRESS), obj)
    }

    /** The XMB's own window, as the dialog's owner (so it stays on top of it, and the menu waits). */
    private fun owner(title: String): MemorySegment = try {
        Arena.ofConfined().use { a -> findWindowW.invokeWithArguments(wide(a, "SunAwtFrame"), wide(a, title)) as MemorySegment }
    } catch (e: Throwable) { MemorySegment.NULL }

    /**
     * Shows the picker and waits: the chosen file or folder, or null if it was cancelled.
     * [types] are the file types offered, as (name, extensions); "All files" is added after them.
     */
    fun open(title: String, folders: Boolean, types: List<Pair<String, List<String>>>, ownerTitle: String, okLabel: String? = null): File? {
        var result: File? = null
        var failed = false
        val t = Thread({
            try { result = show(title, folders, types, ownerTitle, okLabel) } catch (e: Throwable) {
                if (System.getenv("XMB_DEBUG") != null) System.err.println("File dialog: $e")
                failed = true
            }
        }, "file-dialog")
        // While it is open, the menu keeps drawing (its window is disabled by the dialog, so it takes no input).
        val loop = java.awt.Toolkit.getDefaultToolkit().systemEventQueue.createSecondaryLoop()
        t.isDaemon = true
        if (java.awt.EventQueue.isDispatchThread()) {
            val waiter = Thread({ t.join(); loop.exit() }, "file-dialog-wait").apply { isDaemon = true }
            t.start(); waiter.start()
            loop.enter()
        } else {
            t.start(); t.join()
        }
        if (failed) throw Unavailable()
        return result
    }

    private fun show(title: String, folders: Boolean, types: List<Pair<String, List<String>>>, ownerTitle: String, okLabel: String?): File? {
        val init = coInitializeEx.invokeWithArguments(MemorySegment.NULL, COINIT_APARTMENTTHREADED) as Int
        try {
            Arena.ofConfined().use { a ->
                val out = a.allocate(ADDRESS)
                val hr = coCreateInstance.invokeWithArguments(CLSID_FILE_OPEN_DIALOG, MemorySegment.NULL, CLSCTX_INPROC_SERVER, IID_FILE_OPEN_DIALOG, out) as Int
                if (hr < 0) throw IllegalStateException("CoCreateInstance 0x%08x".format(hr))
                val dlg = out.get(ADDRESS, 0)
                try {
                    val opts = a.allocate(JAVA_INT)
                    call(dlg, GET_OPTIONS, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS), dlg, opts)
                    var o = opts.get(JAVA_INT, 0) or FOS_FORCEFILESYSTEM or FOS_PATHMUSTEXIST
                    o = if (folders) o or FOS_PICKFOLDERS else o or FOS_FILEMUSTEXIST
                    call(dlg, SET_OPTIONS, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT), dlg, o)
                    call(dlg, SET_TITLE, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS), dlg, wide(a, title))
                    if (okLabel != null) call(dlg, SET_OK_LABEL, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS), dlg, wide(a, okLabel))
                    if (!folders && types.isNotEmpty()) {
                        // COMDLG_FILTERSPEC: { name, "*.png;*.jpg" } pairs.
                        val all = types + ("All files" to listOf("*"))
                        val spec = a.allocate(16L * all.size)
                        all.forEachIndexed { i, (name, exts) ->
                            val pattern = exts.joinToString(";") { if (it == "*") "*.*" else "*.$it" }
                            val label = if (name == "All files") name else "$name (${exts.joinToString(", ") { it.uppercase() }})"
                            spec.set(ADDRESS, 16L * i, wide(a, label))
                            spec.set(ADDRESS, 16L * i + 8, wide(a, pattern))
                        }
                        call(dlg, SET_FILE_TYPES, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS), dlg, all.size, spec)
                    }
                    closeForTest(title)
                    val shown = call(dlg, SHOW, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS), dlg, owner(ownerTitle)) as Int
                    if (shown == HRESULT_CANCELLED) return null
                    if (shown < 0) throw IllegalStateException("Show 0x%08x".format(shown))
                    val itemOut = a.allocate(ADDRESS)
                    if ((call(dlg, GET_RESULT, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS), dlg, itemOut) as Int) < 0) return null
                    val item = itemOut.get(ADDRESS, 0)
                    try {
                        val nameOut = a.allocate(ADDRESS)
                        if ((call(item, ITEM_GET_DISPLAY_NAME, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS), item, SIGDN_FILESYSPATH, nameOut) as Int) < 0) return null
                        val p = nameOut.get(ADDRESS, 0)
                        val path = readWide(p)
                        coTaskMemFree.invokeWithArguments(p)
                        return File(path)
                    } finally {
                        release(item)
                    }
                } finally {
                    release(dlg)
                }
            }
        } finally {
            if (init >= 0) coUninitialize.invokeWithArguments()
        }
    }
}
