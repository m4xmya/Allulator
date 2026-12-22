package dev.nxnative.android

import android.content.Context
import android.net.Uri
import com.allulator.core.LosslessFile
import java.io.File

/** The Switch 2 engine's copy of Lossless.dll. */
internal object NxLossless : LosslessFile {
    override fun added(ctx: Context): Boolean = Lsfg.find(ctx) != null

    override fun install(ctx: Context, dll: File): String? =
        if (!NxLibrary.mayRead(ctx, dll)) NxLibrary.NO_ACCESS else Lsfg.install(ctx, Uri.fromFile(dll))?.let { "This file cannot be used: $it" }

    override fun delete(ctx: Context): String? {
        Lsfg.privateCopy(ctx).delete()
        // Lsfg.find also looks where people keep it, and takes a copy from there again
        return if (added(ctx)) "Switch 2 games still find a Lossless.dll in Documents, Switch2 or Download. Delete that one too." else null
    }
}
