package com.allulator.app

import android.app.Application

/**
 * The one Application of the app (P09). Each engine had its own: WinlatorApplication (wine) and NxApp (nx). P10
 * moves their start-up here, run only in the processes that need it.
 */
class AllulatorApp : Application()
