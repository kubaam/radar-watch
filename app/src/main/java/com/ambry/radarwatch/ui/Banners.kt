package com.ambry.radarwatch.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ambry.radarwatch.core.Banner
import com.ambry.radarwatch.core.Units

/** What the phone is warning about right now; every card slides in and leaves by itself. */
@Composable
internal fun Banners(banners: List<Banner>, modifier: Modifier = Modifier) {
    Column(modifier.widthIn(max = 480.dp).fillMaxWidth()) {
        for (slot in Banner.Slot.entries) key(slot) {
            val banner = banners.find { it.slot == slot }
            // The card must keep its text while it is leaving.
            var last by remember { mutableStateOf(banner) }
            SideEffect { if (banner != null) last = banner }
            AnimatedVisibility(banner != null, enter = expandVertically() + slideInVertically { -it } + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                (banner ?: last)?.let { BannerCard(it) }
            }
        }
    }
}

@Composable
private fun BannerCard(banner: Banner) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.padding(vertical = 4.dp).fillMaxWidth().background(if (banner.urgent) SignRed else Asphalt.copy(alpha = 0.96f), shape)
            .border(2.dp, if (banner.urgent) SignWhite else WorkAmber, shape).padding(horizontal = 14.dp, vertical = 12.dp),
        Arrangement.spacedBy(10.dp),
    ) {
        BoxWithConstraints {
            // Beside the signs would be room for a few letters only, in split screen for example.
            if (maxWidth < 260.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { BannerSign(banner, 38.dp); BannerLimit(banner, 38.dp) }
                    BannerWords(banner, 18.sp, 14.sp)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    BannerSign(banner, 52.dp)
                    BannerWords(banner, 22.sp, 16.sp, Modifier.weight(1f))
                    BannerLimit(banner, 54.dp)
                }
            }
        }
        banner.progress?.let { percent ->
            LinearProgressIndicator(
                progress = { percent / 100f }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                color = if (banner.urgent) SignWhite else WorkAmber, trackColor = SignWhite.copy(alpha = 0.25f), gapSize = 0.dp, drawStopIndicator = {},
            )
        }
    }
}

@Composable
private fun BannerSign(banner: Banner, size: Dp) {
    val kind = banner.kind
    if (kind != null) KindIcon(kind, size) else Icon(Icons.Filled.Warning, null, Modifier.size(size * 0.85f), if (banner.urgent) SignWhite else WorkAmber)
}

@Composable
private fun BannerLimit(banner: Banner, size: Dp) {
    banner.limitKph?.let { LimitSign(Units.speed(it), size) }
}

@Composable
private fun BannerWords(banner: Banner, title: TextUnit, text: TextUnit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(banner.title, color = SignWhite, fontSize = title, lineHeight = title * 1.2f, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (banner.text.isNotEmpty()) Text(banner.text, color = SignWhite, fontSize = text, lineHeight = text * 1.3f, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}
