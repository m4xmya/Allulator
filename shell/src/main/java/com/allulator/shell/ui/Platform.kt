package com.allulator.shell.ui

import com.allulator.core.GameRef
import com.allulator.ui.PlatformLook

/** Where the game comes from, as Home writes it under the game. */
val GameRef.platform: String get() = PlatformLook.of(engine).label
