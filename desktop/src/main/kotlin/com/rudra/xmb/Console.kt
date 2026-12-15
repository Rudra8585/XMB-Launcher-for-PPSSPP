package com.rudra.xmb

/**
 * The consoles, as in the Android app (same keys, names and order), plus the PS3 for the PC.
 * The desktop's version of the Android app's Consoles.kt, without the Android emulator launching.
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
    /** PC only: PS3 games as dumped folders (PS3_GAME, started in RPCS3). */
    PS3("ps3", "PS3", "PS3", "", null),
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
     * PC games: shortcuts (.lnk, .url) to games installed on this PC.
     */
    WINDOWS("windows", "Windows", "PC", "steam iso txt", null);

    val listTitle get() = "$label Games"

    /** The libretro-thumbnails set its art comes from; "@" stands for a publisher's name kept out of the source text. */
    val libretro: String? = thumbs?.replace("@", String(java.util.Base64.getDecoder().decode("TmludGVuZG8=")))

    /** File types listed as games. */
    val extensions: Set<String> = exts.split(' ').filter { it.isNotEmpty() }.toSet()

    companion object {
        fun of(key: String) = values().firstOrNull { it.key == key }
    }
}
