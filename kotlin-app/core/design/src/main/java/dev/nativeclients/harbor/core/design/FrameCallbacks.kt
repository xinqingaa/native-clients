package dev.nativeclients.harbor.core.design

import android.os.Build
import android.view.View
import androidx.core.view.doOnPreDraw

fun View.afterNextDraw(block: () -> Unit) {
    doOnPreDraw {
        if (Build.VERSION.SDK_INT >= 29 && isHardwareAccelerated) {
            viewTreeObserver.registerFrameCommitCallback { post { block() } }
        } else {
            post { block() }
        }
    }
    invalidate()
}
