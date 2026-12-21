package com.winlator.cmod

/** Allulator: the parts of Winlator the app leaves out (docs/ALLULATOR_PLAN.md Q3, P09). */
object AllulatorFlags {
    /** Steam, GOG and itch.io (Q3: no stores in v1). The app's manifest removes their screens and services, so nothing may open them. */
    const val STORES = false
}
