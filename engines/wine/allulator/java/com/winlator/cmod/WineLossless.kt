package com.winlator.cmod

import android.content.Context
import com.allulator.core.LosslessFile
import com.winlator.cmod.lsfg.LosslessScaling
import java.io.File

/** The Windows engine's copy of Lossless.dll. */
internal object WineLossless : LosslessFile {
    override fun added(ctx: Context): Boolean = LosslessScaling.getStatus(ctx, true) == LosslessScaling.STATUS_OK

    override fun install(ctx: Context, dll: File): String? = when (LosslessScaling.installFrom(ctx, dll)) {
        LosslessScaling.STATUS_OK -> null
        LosslessScaling.STATUS_UNREADABLE_FILE, LosslessScaling.STATUS_NOT_INSTALLED -> "This file can't be read."
        LosslessScaling.STATUS_CACHE_UNUSABLE -> "The file could not be saved. Check that the phone has free space."
        else -> "This is not the Lossless.dll of Lossless Scaling, or it is a version that can't be used here."
    }

    override fun delete(ctx: Context): String? {
        LosslessScaling.clear(ctx)
        return null
    }
}
