package com.example.msgsaver

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.startapp.sdk.ads.banner.Banner

/** Start.io banner. SDK manifest provider se khud init hota hai. */
@Composable
fun BannerAd(enabled: Boolean = true) {
    if (!enabled) return
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { ctx -> Banner(ctx) }
    )
}
