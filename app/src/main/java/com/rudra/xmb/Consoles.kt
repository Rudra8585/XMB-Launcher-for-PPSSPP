package com.rudra.xmb

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/** A publisher name used only in box-art set names on libretro's server; written encoded so it isn't spelled out here. */
private val PUBLISHER: String = String(android.util.Base64.decode("TmludGVuZG8=", android.util.Base64.DEFAULT))

/**
 * The systems whose games can be listed: the PlayStations and Android games, and the other consoles a
 * front-end such as Beacon offers. Each has the file types it lists, a short name for its icon, and
 * the libretro-thumbnails set its box art comes from (null where there is none).
 */
enum class Console(
    val key: String,
    val label: String,
    val short: String,
    exts: String,
    thumbs: String?,
) {

    PSP("psp", "PSP", "PSP", "iso cso", "Sony_-_PlayStation_Portable"),
    PS2("ps2", "PS2", "PS2", "iso chd cso cue bin img gz m3u", "Sony_-_PlayStation_2"),
    PS1("ps1", "PS1", "PS1", "cue chd pbp m3u iso img bin ecm", "Sony_-_PlayStation"),
    /** Android games: the apps the user chose, shown and started like any console's games. */
    ANDROID("android", "Android", "APP", "", null),
    NES("nes", "NES", "NES", "nes fds unf unif zip 7z", "@_-_@_Entertainment_System"),
    SNES("snes", "SNES", "SNES", "sfc smc fig swc bs zip 7z", "@_-_Super_@_Entertainment_System"),
    N64("n64", "N64", "N64", "n64 z64 v64 zip 7z", "@_-_@_64"),
    GAMECUBE("gc", "GameCube", "GC", "iso gcm gcz rvz ciso nkit dol m3u", "@_-_GameCube"),
    WII("wii", "Wii", "Wii", "iso wbfs rvz gcz wad ciso m3u", "@_-_Wii"),
    WIIU("wiiu", "Wii U", "Wii U", "wua wux wud rpx", null),
    SWITCH("switch", "Switch", "NSW", "nsp xci nca nro", null),
    GB("gb", "Game Boy", "GB", "gb zip 7z", "@_-_Game_Boy"),
    GBC("gbc", "Game Boy Color", "GBC", "gbc zip 7z", "@_-_Game_Boy_Color"),
    GBA("gba", "Game Boy Advance", "GBA", "gba zip 7z", "@_-_Game_Boy_Advance"),
    NDS("nds", "DS", "DS", "nds zip 7z", "@_-_@_DS"),
    N3DS("3ds", "3DS", "3DS", "3ds cci cia cxi 3dsx", "@_-_@_3DS"),
    VB("vb", "Virtual Boy", "VB", "vb vboy zip", "@_-_Virtual_Boy"),
    GENESIS("genesis", "Genesis", "MD", "md gen smd bin zip 7z", "Sega_-_Mega_Drive_-_Genesis"),
    SMS("sms", "Master System", "SMS", "sms zip 7z", "Sega_-_Master_System_-_Mark_III"),
    GG("gg", "Game Gear", "GG", "gg zip 7z", "Sega_-_Game_Gear"),
    SEGACD("segacd", "Sega CD", "MCD", "cue chd iso m3u", "Sega_-_Mega-CD_-_Sega_CD"),
    S32X("32x", "Sega 32X", "32X", "32x zip 7z", "Sega_-_32X"),
    SATURN("saturn", "Saturn", "SAT", "cue chd iso ccd m3u", "Sega_-_Saturn"),
    DREAMCAST("dc", "Dreamcast", "DC", "cdi gdi chd cue m3u", "Sega_-_Dreamcast"),
    PCE("pce", "TurboGrafx-16", "PCE", "pce sgx cue chd zip", "NEC_-_PC_Engine_-_TurboGrafx_16"),
    NGP("ngp", "Neo Geo Pocket", "NGP", "ngp ngc zip", "SNK_-_Neo_Geo_Pocket_Color"),
    NEOGEO("neogeo", "Neo Geo", "NEO", "zip 7z", "SNK_-_Neo_Geo"),
    ARCADE("arcade", "Arcade", "ARC", "zip 7z chd", "FBNeo_-_Arcade_Games"),
    A2600("atari2600", "Atari 2600", "2600", "a26 bin zip", "Atari_-_2600"),
    A7800("atari7800", "Atari 7800", "7800", "a78 bin zip", "Atari_-_7800"),
    LYNX("lynx", "Atari Lynx", "LYNX", "lnx zip", "Atari_-_Lynx"),
    JAGUAR("jaguar", "Atari Jaguar", "JAG", "j64 jag zip", "Atari_-_Jaguar"),
    WSWAN("wswan", "WonderSwan", "WS", "ws wsc zip", "Bandai_-_WonderSwan_Color"),
    T3DO("3do", "3DO", "3DO", "iso cue chd", "The_3DO_Company_-_3DO"),
    MSX("msx", "MSX", "MSX", "rom mx1 mx2 dsk zip", "Microsoft_-_MSX"),
    /**
     * PC games run in GameHub Lite or GameNative. As in Beacon, each game is a small file named after
     * it whose first line is the game's ID in that app (a Steam app ID, or GameHub's local game ID).
     */
    WINDOWS("windows", "Windows", "PC", "steam iso txt", null);

    /** The libretro-thumbnails set; "@" stands for a publisher's name kept out of the source text. */
    val libretro: String? = thumbs?.replace("@", PUBLISHER)

    val listTitle get() = "$label Games"

    /** Its games come from folders the user picks (all but Android, whose games are apps). */
    val hasFolders get() = this != ANDROID

    /** File types listed as games. .bin and .img only count when no .cue in the folder describes them. */
    val extensions: Set<String> = exts.split(' ').filter { it.isNotEmpty() }.toSet()

    /** The original three, whose discs carry a PlayStation disc ID. */
    val isPlayStation get() = this == PS1 || this == PS2 || this == PSP

    companion object {
        fun of(key: String) = values().firstOrNull { it.key == key }
        /** The consoles in the Game menu on a first start. */
        /** What the Game menu showed before it started empty; kept for those who updated. */
        val DEFAULT = listOf(PSP, PS2, PS1, ANDROID)
    }
}

/**
 * An emulator app and how it takes a game. Taken from how other Android front-ends start each one:
 * [How.BOOT_PATH] puts the file's URI in a "bootPath" extra, [How.VIEW] sends it as the intent's data,
 * [How.ISO_NAME] gives ePSXe a plain file path, [How.EXTRA] puts it in the extra [extra] (a path when
 * [path] is set), and [How.RETROARCH] starts RetroArch with the libretro [core].
 */
class Emulator(
    val pkg: String,
    val activity: String?,
    val how: How,
    val name: String,
    val extra: String? = null,
    val path: Boolean = false,
    val core: String? = null,
) {
    enum class How { BOOT_PATH, VIEW, ISO_NAME, EXTRA, RETROARCH, GAMEHUB, GAMENATIVE, PPSSPP }

    /**
     * AetherSX2 and the NetherSX2 builds crash if their game screen is the first thing opened (it
     * returns before setting itself up when the app isn't running yet). They are opened normally
     * first, and given the game a moment later; they also take a plain file path, as they read the
     * game folders themselves.
     */
    val needsWarmUp get() = pkg.startsWith("xyz.aethersx2.")

    /** A RetroArch core keeps one app for many consoles apart in lists: "RetroArch (mGBA)". */
    val key get() = if (core != null) "$pkg#$core" else pkg
}

object Emulators {
    private fun view(pkg: String, name: String) = Emulator(pkg, null, Emulator.How.VIEW, name)
    private val RETROARCH = listOf("com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32")
    private fun retro(core: String, coreName: String) = RETROARCH.map { Emulator(it, null, Emulator.How.RETROARCH, "RetroArch ($coreName)", core = core) }

    private val DOLPHIN = listOf(
        Emulator("org.dolphinemu.dolphinemu", "org.dolphinemu.dolphinemu.ui.main.MainActivity", Emulator.How.EXTRA, "Dolphin", extra = "AutoStartFile"),
        Emulator("org.dolphinemu.mmjr", "org.dolphinemu.dolphinemu.ui.main.MainActivity", Emulator.How.EXTRA, "Dolphin MMJR", extra = "AutoStartFile"),
    )
    private val EXPLUS_MD = view("com.explusalpha.MdEmu", "MD.emu")

    private val KNOWN: Map<Console, List<Emulator>> = mapOf(
        Console.PSP to listOf(
            Emulator(Ppsspp.GOLD, null, Emulator.How.PPSSPP, "PPSSPP Gold"),
            Emulator(Ppsspp.FREE, null, Emulator.How.PPSSPP, "PPSSPP"),
        ) + retro("ppsspp", "PPSSPP"),
        Console.PS2 to listOf(
            Emulator("xyz.aethersx2.android", "xyz.aethersx2.android.EmulationActivity", Emulator.How.BOOT_PATH, "NetherSX2"),
            Emulator("xyz.aethersx2.tturnip", "xyz.aethersx2.android.EmulationActivity", Emulator.How.BOOT_PATH, "NetherSX2 Turnip"),
            Emulator("xyz.aethersx2.cturnip", "xyz.aethersx2.android.EmulationActivity", Emulator.How.BOOT_PATH, "NetherSX2 Turnip Classic"),
            Emulator("com.armsx2", "com.armsx2.MainActivity", Emulator.How.VIEW, "ARMSX2"),
            Emulator("come.nanodata.armsx2", "com.armsx2.MainActivity", Emulator.How.VIEW, "ARMSX2"),
            Emulator("com.armsx2.nightly", "com.armsx2.MainActivity", Emulator.How.VIEW, "ARMSX2 Nightly"),
            Emulator("com.sbro.emucorex", "com.sbro.emucorex.MainActivity", Emulator.How.VIEW, "EmuCoreX"),
            Emulator("com.virtualapplications.play", "com.virtualapplications.play.MainActivity", Emulator.How.VIEW, "Play!"),
        ),
        Console.PS1 to listOf(
            Emulator("com.github.stenzek.duckstation", "com.github.stenzek.duckstation.EmulationActivity", Emulator.How.BOOT_PATH, "DuckStation"),
            Emulator("com.epsxe.ePSXe", "com.epsxe.ePSXe.ePSXe", Emulator.How.ISO_NAME, "ePSXe"),
            Emulator("com.emulator.fpse64", "com.emulator.fpse64.Main", Emulator.How.VIEW, "FPse64"),
            Emulator("com.emulator.fpse", "com.emulator.fpse.Main", Emulator.How.VIEW, "FPse"),
            Emulator("com.nanodata.armsx", "com.armsx2.Main", Emulator.How.VIEW, "ARMSX1"),
        ) + retro("swanstation", "SwanStation") + retro("pcsx_rearmed", "PCSX ReARMed"),
        Console.NES to listOf(view("com.explusalpha.NesEmu", "NES.emu")) + retro("fceumm", "FCEUmm") + retro("nestopia", "Nestopia"),
        Console.SNES to listOf(view("com.explusalpha.Snes9xPlus", "Snes9x EX+")) + retro("snes9x", "Snes9x"),
        Console.N64 to listOf(
            view("org.mupen64plusae.v3.fzurita", "Mupen64Plus FZ"), view("org.mupen64plusae.v3.fzurita.pro", "Mupen64Plus FZ Pro"),
            view("org.mupen64plusae.v3.alpha", "Mupen64Plus AE"),
        ) + retro("mupen64plus_next_gles3", "Mupen64Plus-Next"),
        Console.GAMECUBE to DOLPHIN + retro("dolphin", "Dolphin"),
        Console.WII to DOLPHIN + retro("dolphin", "Dolphin"),
        Console.WIIU to listOf(view("info.cemu.cemu", "Cemu")),
        Console.SWITCH to listOf(
            view("dev.eden.eden_emulator", "Eden"), view("org.citron.citron_emu", "Citron"),
            view("org.sudachi.sudachi_emu", "Sudachi"), view("org.yuzu.yuzu_emu", "yuzu"),
        ),
        Console.GB to listOf(
            view("com.fastemulator.gbc", "My OldBoy!"), view("it.dbtecno.pizzaboypro", "Pizza Boy GBC Pro"),
            view("it.dbtecno.pizzaboy", "Pizza Boy GBC"), view("com.explusalpha.GbcEmu", "GBC.emu"),
        ) + retro("gambatte", "Gambatte") + retro("mgba", "mGBA"),
        Console.GBC to listOf(
            view("com.fastemulator.gbc", "My OldBoy!"), view("it.dbtecno.pizzaboypro", "Pizza Boy GBC Pro"),
            view("it.dbtecno.pizzaboy", "Pizza Boy GBC"), view("com.explusalpha.GbcEmu", "GBC.emu"),
        ) + retro("gambatte", "Gambatte") + retro("mgba", "mGBA"),
        Console.GBA to listOf(
            view("com.fastemulator.gba", "My Boy!"), view("com.fastemulator.gbafree", "My Boy! Free"),
            view("it.dbtecno.pizzaboygbapro", "Pizza Boy GBA Pro"), view("it.dbtecno.pizzaboygba", "Pizza Boy GBA"),
            view("com.explusalpha.GbaEmu", "GBA.emu"), view("com.johnemulators.johngba", "John GBA"),
        ) + retro("mgba", "mGBA") + retro("gpsp", "gpSP"),
        Console.NDS to listOf(
            Emulator("com.dsemu.drastic", "com.dsemu.drastic.DraSticActivity", Emulator.How.EXTRA, "DraStic", extra = "GAMEPATH", path = true),
            Emulator("me.magnum.melonds", "me.magnum.melonds.ui.emulator.EmulatorActivity", Emulator.How.EXTRA, "melonDS", extra = "uri"),
            view("me.magnum.melonds.nightly", "melonDS Nightly"),
        ) + retro("melondsds", "melonDS DS") + retro("desmume", "DeSmuME"),
        Console.N3DS to listOf(
            view("io.github.azahar_emu.azahar", "Azahar"), view("org.azahar_emu.azahar", "Azahar"),
            view("io.github.lime3ds.android", "Lime3DS"), view("io.github.borked3ds.android", "Borked3DS"),
            view("org.citra.emu", "Citra"), view("org.citra.citra_emu", "Citra"), view("io.github.mandarine3ds.mandarine", "Mandarine"),
        ) + retro("citra", "Citra"),
        Console.VB to retro("mednafen_vb", "Beetle VB"),
        Console.GENESIS to listOf(EXPLUS_MD) + retro("genesis_plus_gx", "Genesis Plus GX") + retro("picodrive", "PicoDrive"),
        Console.SMS to listOf(EXPLUS_MD) + retro("genesis_plus_gx", "Genesis Plus GX"),
        Console.GG to listOf(EXPLUS_MD) + retro("genesis_plus_gx", "Genesis Plus GX"),
        Console.SEGACD to listOf(EXPLUS_MD) + retro("genesis_plus_gx", "Genesis Plus GX"),
        Console.S32X to listOf(EXPLUS_MD) + retro("picodrive", "PicoDrive"),
        Console.SATURN to listOf(
            Emulator("org.devmiyax.yabasanshioro2", "org.uoyabause.android.Yabause", Emulator.How.EXTRA, "Yaba Sanshiro 2", extra = "org.uoyabause.android.FileNameEx"),
            Emulator("org.devmiyax.yabasanshioro2.pro", "org.uoyabause.android.Yabause", Emulator.How.EXTRA, "Yaba Sanshiro 2 Pro", extra = "org.uoyabause.android.FileNameEx"),
            view("com.explusalpha.SaturnEmu", "Saturn.emu"),
        ) + retro("yabasanshiro", "YabaSanshiro"),
        Console.DREAMCAST to listOf(view("com.flycast.emulator", "Flycast"), view("io.recompiled.redream", "Redream")) + retro("flycast", "Flycast"),
        Console.PCE to listOf(view("com.explusalpha.PceEmu", "PCE.emu")) + retro("mednafen_pce_fast", "Beetle PCE"),
        Console.NGP to listOf(view("com.explusalpha.NgpEmu", "NGP.emu")) + retro("mednafen_ngp", "Beetle NeoPop"),
        Console.NEOGEO to listOf(view("com.seleuco.mame4d2024", "MAME4droid"), view("com.seleuco.mame4droid", "MAME4droid")) + retro("fbneo", "FinalBurn Neo"),
        Console.ARCADE to listOf(view("com.seleuco.mame4d2024", "MAME4droid"), view("com.seleuco.mame4droid", "MAME4droid")) + retro("fbneo", "FinalBurn Neo") + retro("mame2003_plus", "MAME 2003-Plus"),
        Console.A2600 to listOf(view("com.explusalpha.A2600Emu", "2600.emu")) + retro("stella", "Stella"),
        Console.A7800 to listOf(view("com.explusalpha.A7800Emu", "7800.emu")) + retro("prosystem", "ProSystem"),
        Console.LYNX to listOf(view("com.explusalpha.LynxEmu", "Lynx.emu")) + retro("handy", "Handy"),
        Console.JAGUAR to retro("virtualjaguar", "Virtual Jaguar"),
        Console.WSWAN to listOf(view("com.explusalpha.SwanEmu", "Swan.emu")) + retro("mednafen_wswan", "Beetle WonderSwan"),
        Console.T3DO to retro("opera", "Opera"),
        Console.MSX to listOf(view("com.explusalpha.MsxEmu", "MSX.emu")) + retro("bluemsx", "blueMSX"),
        Console.WINDOWS to listOf(
            Emulator("gamehub.lite", GAMEHUB_DETAIL, Emulator.How.GAMEHUB, "GameHub Lite"),
            Emulator("com.gamehub.lite", GAMEHUB_DETAIL, Emulator.How.GAMEHUB, "GameHub Lite"),
            Emulator("app.gamenative", "app.gamenative.MainActivity", Emulator.How.GAMENATIVE, "GameNative"),
        ),
    )

    private fun installed(ctx: Context, pkg: String) = try {
        ctx.packageManager.getApplicationInfo(pkg, 0); true
    } catch (e: Exception) {
        false
    }

    /** The known emulators for [console] that are installed, as (key, name to show). */
    fun installedFor(ctx: Context, console: Console): List<Pair<String, String>> =
        KNOWN[console].orEmpty().filter { installed(ctx, it.pkg) }.distinctBy { it.key }
            .map { it.key to (if (it.core != null) it.name else label(ctx, it.pkg)) }

    fun label(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationInfo(pkg, 0).loadLabel(ctx.packageManager).toString()
    } catch (e: Exception) {
        pkg
    }

    /** The name to show for a chosen emulator key (a package, or "package#core" for RetroArch). */
    fun nameOf(ctx: Context, console: Console, key: String): String =
        KNOWN[console].orEmpty().firstOrNull { it.key == key && it.core != null }?.name ?: label(ctx, key.substringBefore('#'))

    /**
     * The emulator to use for [console]: the user's choice if it is still installed, otherwise the
     * first known one that is. Any other app the user picked is sent the game as a plain "view" intent.
     */
    fun pick(ctx: Context, console: Console, chosen: String?): Emulator? {
        val known = KNOWN[console].orEmpty()
        if (chosen != null && installed(ctx, chosen.substringBefore('#'))) {
            return known.firstOrNull { it.key == chosen }
                ?: known.firstOrNull { it.pkg == chosen && it.core == null }
                ?: Emulator(chosen.substringBefore('#'), null, Emulator.How.VIEW, label(ctx, chosen.substringBefore('#')))
        }
        return known.firstOrNull { installed(ctx, it.pkg) }
    }

    /** How much later than usual the game itself starts with [emu] (see [Emulator.needsWarmUp]). */
    fun startDelayMs(emu: Emulator) = if (emu.needsWarmUp) WARM_UP_MS else 0L

    fun launch(ctx: Context, emu: Emulator, game: Uri, tree: Uri?): Boolean {
        if (emu.needsWarmUp) {
            val open = ctx.packageManager.getLaunchIntentForPackage(emu.pkg) ?: return false
            try {
                ctx.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            } catch (e: Exception) {
                return false
            }
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ start(ctx, emu, game, tree) }, WARM_UP_MS)
            return true
        }
        return start(ctx, emu, game, tree)
    }

    private const val GAMEHUB_DETAIL = "com.xj.landscape.launcher.ui.gamedetail.GameDetailActivity"

    /** The game's ID in a PC game app: the first line of its file. */
    private fun gameIdIn(ctx: Context, game: Uri): String? = try {
        ctx.contentResolver.openInputStream(game)!!.use { String(it.readBytes().take(4096).toByteArray()) }
            .lineSequence().map { it.trim().removePrefix("﻿") }.firstOrNull { it.isNotEmpty() }
    } catch (e: Exception) {
        null
    }

    /** GameHub Lite and GameNative start a game from its ID, the way Beacon starts them. */
    private fun startPcGame(ctx: Context, emu: Emulator, game: Uri): Boolean {
        val id = gameIdIn(ctx, game) ?: return false
        val intent = Intent().setClassName(emu.pkg, emu.activity!!)
        if (emu.how == Emulator.How.GAMEHUB) {
            intent.action = "gamehub.lite.LAUNCH_GAME"
            // Beacon hands the ID over as both kinds; GameHub uses whichever it knows.
            intent.putExtra("localGameId", id).putExtra("steamAppId", id).putExtra("autoStartGame", true)
        } else {
            intent.action = "app.gamenative.LAUNCH_GAME"
            intent.putExtra("app_id", id.toIntOrNull() ?: return false)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        return try {
            ctx.startActivity(intent); true
        } catch (e: Exception) {
            false
        }
    }

    private fun start(ctx: Context, emu: Emulator, game: Uri, tree: Uri?): Boolean {
        if (emu.how == Emulator.How.RETROARCH) return startRetroArch(ctx, emu, game)
        if (emu.how == Emulator.How.PPSSPP) return Ppsspp.launch(ctx, emu.pkg, game)
        if (emu.how == Emulator.How.GAMEHUB || emu.how == Emulator.How.GAMENATIVE) return startPcGame(ctx, emu, game)
        val intent = Intent(if (emu.how == Emulator.How.VIEW || emu.how == Emulator.How.EXTRA) Intent.ACTION_VIEW else Intent.ACTION_MAIN)
        if (emu.activity != null) intent.setClassName(emu.pkg, emu.activity) else intent.setPackage(emu.pkg)
        // Warmed-up emulators are already open: their game screen goes on top, not in a new task.
        when (emu.how) {
            Emulator.How.BOOT_PATH -> {
                intent.putExtra("bootPath", (if (emu.needsWarmUp) filePath(game) else null) ?: game.toString())
                intent.putExtra("resumeState", false) // DuckStation: start the game, not its last save state
            }
            Emulator.How.VIEW -> intent.data = game
            Emulator.How.ISO_NAME -> intent.putExtra("com.epsxe.ePSXe.isoName", filePath(game) ?: game.toString())
            Emulator.How.EXTRA -> intent.putExtra(emu.extra, (if (emu.path) filePath(game) else null) ?: game.toString())
            else -> {}
        }
        // Read access to the game, and to the rest of its folder for games in several files (.cue and .bin).
        intent.clipData = ClipData.newRawUri("game", game).apply { if (tree != null) addItem(ClipData.Item(tree)) }
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        )
        if (!emu.needsWarmUp) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return try {
            ctx.startActivity(intent); true
        } catch (e: ActivityNotFoundException) {
            // Some apps only take the file with a type, or (yuzu and its forks) under another action.
            if (emu.activity == null) {
                try {
                    ctx.startActivity(intent.setDataAndType(game, "application/octet-stream")); true
                } catch (e2: Exception) {
                    try {
                        ctx.startActivity(intent.setAction("android.nfc.action.TECH_DISCOVERED").setData(game)); true
                    } catch (e3: Exception) {
                        false
                    }
                }
            } else false
        } catch (e: Exception) {
            false
        }
    }

    /** RetroArch takes a plain file path and the core to run it with, as other front-ends start it. */
    private fun startRetroArch(ctx: Context, emu: Emulator, game: Uri): Boolean {
        val path = filePath(game) ?: return false
        val pkg = emu.pkg
        val apk = try { ctx.packageManager.getApplicationInfo(pkg, 0).sourceDir } catch (e: Exception) { null }
        val intent = Intent(Intent.ACTION_MAIN).setClassName(pkg, "com.retroarch.browser.retroactivity.RetroActivityFuture")
            .putExtra("ROM", path)
            .putExtra("LIBRETRO", "/data/data/$pkg/cores/${emu.core}_libretro_android.so")
            .putExtra("CONFIGFILE", "/storage/emulated/0/Android/data/$pkg/files/retroarch.cfg")
            .putExtra("DATADIR", "/data/data/$pkg")
            .putExtra("SDCARD", "/storage/emulated/0")
            .putExtra("EXTERNAL", "/storage/emulated/0/Android/data/$pkg/files")
            .putExtra("IME", "com.android.inputmethod.latin/.LatinIME")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (apk != null) intent.putExtra("APK", apk)
        return try { ctx.startActivity(intent); true } catch (e: Exception) { false }
    }

    private const val WARM_UP_MS = 1500L

    /** /storage/... for a file on shared storage, for emulators that want a path rather than a URI. */
    fun filePath(uri: Uri): String? = try {
        val id = DocumentsContract.getDocumentId(uri)
        val volume = id.substringBefore(':')
        val path = id.substringAfter(':')
        if (volume.equals("primary", true)) "/storage/emulated/0/$path" else "/storage/$volume/$path"
    } catch (e: Exception) {
        null
    }
}
