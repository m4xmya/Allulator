package com.allulator.shell.ui

import com.allulator.core.GameRef
import com.allulator.ui.PlatformLook

/** Where the game comes from, as Home writes it under the game. */
val GameRef.platform: String get() = PlatformLook.of(engine).label

/** The line under the game's name: its platform, and what there is to say about it now. */
val GameRef.line: String get() = listOf(platform, detail.ifEmpty { statusLabel().orEmpty() }).filter(String::isNotEmpty).joinToString(" · ")
