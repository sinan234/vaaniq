package io.github.sinan234.vaaniq

/**
 * PLAN-V2 P3 hero: approved licensed-Lottie direction (not SceneView).
 * Two pre-rendered animations layered — glossy liquid orb core +
 * orbiting rings — with voice-state speed and mic-level scale.
 *
 * Assets (Lottie Simple License, free to use; attribution in
 * android/THIRD_PARTY_NOTICES.md and Settings > About):
 *  - res/raw/orb_assistant_asad.json  "Orb Ai Assistant" by AsadShiekh
 *    https://lottiefiles.com/free-animation/orb-ai-assistant-aibaa-B9u3qlIbwH
 *  - res/raw/ai_orb_stefano.json      "AI-orb" by Stefano
 *    https://lottiefiles.com/free-animation/ai-orb-SDMO63Mmb0
 * No Iron Man / Jarvis IP assets. Reduce-motion pauses both layers on a
 * composed frame; load failure falls back to the static soundwave mark so
 * the hero is never blank.
 */

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition

/** True when the user pref or the system animator scale asks for calm UI. */
@Composable
internal fun rememberReduceMotion(pref: Boolean): Boolean {
    val context = LocalContext.current
    val systemOff = remember(context) {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
    return pref || systemOff
}

/** Voice-state inputs for [JarvisHero], bundled to keep the call site short. */
internal data class JarvisHeroConfig(
    val state: VoiceState,
    val audioLevel: Float,
    val reduceMotion: Boolean,
    val heroSize: Dp,
)

@Composable
internal fun JarvisHero(
    config: JarvisHeroConfig,
    onOrb: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = config.state
    val audioLevel = config.audioLevel
    val reduceMotion = config.reduceMotion
    val heroSize = config.heroSize
    val speed = when (state) {
        VoiceState.LISTENING -> 1.35f
        VoiceState.THINKING -> 1.8f
        VoiceState.SPEAKING -> 1.15f
        VoiceState.WAITING -> 0.9f
        VoiceState.ERROR -> 0.4f
        VoiceState.IDLE -> 0.75f
    }
    val reactive = !reduceMotion &&
        (state == VoiceState.LISTENING || state == VoiceState.SPEAKING)
    val targetScale = if (reactive) 1f + audioLevel.coerceIn(0f, 1f) * 0.07f else 1f
    val scale by animateFloatAsState(targetScale, label = "heroScale")

    val orbResult = rememberLottieComposition(
        LottieCompositionSpec.RawRes(R.raw.orb_assistant_asad),
    )
    val ringsResult = rememberLottieComposition(
        LottieCompositionSpec.RawRes(R.raw.ai_orb_stefano),
    )
    val orb = orbResult.value
    val rings = ringsResult.value
    val playing = !reduceMotion
    val orbProgress by animateLottieCompositionAsState(
        composition = orb,
        iterations = LottieConstants.IterateForever,
        isPlaying = playing,
        speed = speed,
    )
    val ringsProgress by animateLottieCompositionAsState(
        composition = rings,
        iterations = LottieConstants.IterateForever,
        isPlaying = playing,
        speed = speed * 0.8f,
    )

    val glow = when (state) {
        VoiceState.LISTENING -> VaaniqTeal
        VoiceState.ERROR -> VaaniqAmber
        VoiceState.THINKING -> VaaniqAccent
        VoiceState.WAITING -> VaaniqTeal
        else -> VaaniqCyan
    }
    Box(
        modifier = modifier.size(heroSize)
            .semantics {
                contentDescription = "Vaaniq core, ${state.name.lowercase()}, tap to talk"
                role = Role.Button
            }
            .clickable(onClick = onOrb),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension / 2f
            drawCircle(
                Brush.radialGradient(
                    listOf(glow.copy(alpha = 0.26f), Color.Transparent), c, r,
                ),
                r, c,
            )
        }
        if (orb == null && rings == null) {
            // Loading or load failure: static mark, never a blank hero.
            SoundwaveMark(heroSize * 0.62f)
        } else {
            LottieAnimation(
                composition = orb,
                progress = { if (reduceMotion) STILL_FRAME else orbProgress },
                modifier = Modifier.fillMaxSize(0.72f).scale(scale),
            )
            LottieAnimation(
                composition = rings,
                progress = { if (reduceMotion) STILL_FRAME else ringsProgress },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private const val STILL_FRAME = 0.35f

/** Soundwave-arc logo mark (option B), drawn to match ic_launcher_foreground. No letter. */
@Composable
internal fun SoundwaveMark(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size).semantics { contentDescription = "Vaaniq logo" }) {
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        val r = this.size.minDimension / 2f
        drawCircle(
            Brush.radialGradient(
                listOf(VaaniqCyan.copy(alpha = 0.20f), Color.Transparent), c, r,
            ),
            r, c,
        )
        // Voice bars: x offset and half-height as fractions of r, teal -> violet.
        val bars = listOf(
            Triple(-0.48f, 0.13f, VaaniqTeal),
            Triple(-0.32f, 0.24f, Color(0xFF00D9C5)),
            Triple(-0.16f, 0.31f, Color(0xFF22D3EE)),
            Triple(0f, 0.35f, Color(0xFF37B6FF)),
            Triple(0.16f, 0.30f, Color(0xFF5B8CFF)),
            Triple(0.32f, 0.20f, VaaniqAccent),
            Triple(0.48f, 0.11f, Color(0xFFA78BFA)),
        )
        val barCenterY = c.y - r * 0.07f
        for ((dx, half, color) in bars) {
            drawLine(
                color,
                Offset(c.x + dx * r, barCenterY - half * r),
                Offset(c.x + dx * r, barCenterY + half * r),
                strokeWidth = r * 0.11f,
                cap = StrokeCap.Round,
            )
        }
        // Tail dot under the sixth bar.
        drawCircle(Color(0xFF22D3EE), r * 0.08f, Offset(c.x + 0.32f * r, c.y + 0.42f * r))
    }
}

/** Deep-space backdrop: gradient, two drifting glows, deterministic stars. */
@Composable
internal fun NebulaBackground(state: VoiceState, reduceMotion: Boolean) {
    val drift = if (reduceMotion) {
        0.5f
    } else {
        val transition = rememberInfiniteTransition(label = "nebula")
        val value by transition.animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(18000, easing = LinearEasing), RepeatMode.Reverse),
            label = "drift",
        )
        value
    }
    Canvas(Modifier.fillMaxSize()) {
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFF070B1C), VaaniqBackground, Color(0xFF03040A)),
            ),
        )
        val glow = if (state == VoiceState.LISTENING) VaaniqTeal else VaaniqCyan
        drawCircle(
            Brush.radialGradient(listOf(glow.copy(alpha = 0.18f), Color.Transparent)),
            radius = size.minDimension * 0.85f,
            center = Offset(size.width * (0.5f + 0.08f * drift), size.height * 0.32f),
        )
        drawCircle(
            Brush.radialGradient(listOf(VaaniqAccent.copy(alpha = 0.15f), Color.Transparent)),
            radius = size.minDimension * 0.7f,
            center = Offset(size.width * (0.85f - 0.1f * drift), size.height * 0.08f),
        )
        var seed = 1234567L
        repeat(90) {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val x = ((seed ushr 33) % 10000) / 10000f * size.width
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val y = ((seed ushr 33) % 10000) / 10000f * size.height
            val tw = 0.25f + 0.55f * (((seed ushr 20) % 100) / 100f)
            drawCircle(Color.White.copy(alpha = tw * 0.45f), radius = 1.4f, center = Offset(x, y))
        }
    }
}

@Composable
internal fun GlassPanel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.widthIn(max = 640.dp).fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    listOf(VaaniqSurface.copy(alpha = 0.82f), VaaniqSurfaceMuted.copy(alpha = 0.72f)),
                ),
            )
            .border(1.dp, VaaniqPanelEdge.copy(alpha = 0.55f), RoundedCornerShape(22.dp))
            .padding(16.dp),
    ) { content() }
}

internal enum class VaaniqTab(val label: String) {
    HOME("Home"), ACTIONS("Actions"), MEMORY("Memory"), HISTORY("History"), SETTINGS("Settings"),
}

@Composable
internal fun VaaniqBottomNav(
    selected: VaaniqTab,
    onTab: (VaaniqTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.widthIn(max = 640.dp).fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(VaaniqSurface.copy(alpha = 0.92f))
            .border(1.dp, VaaniqPanelEdge.copy(alpha = 0.6f), RoundedCornerShape(26.dp))
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VaaniqTab.entries.forEach { tab ->
            val active = tab == selected
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                    .background(if (active) Color(0xFF1B2A52) else Color.Transparent)
                    .semantics {
                        contentDescription = tab.label
                        role = Role.Tab
                        this.selected = active
                    }
                    .clickable { onTab(tab) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                NavIcon(tab, if (active) VaaniqCyan else VaaniqMuted)
                Text(
                    tab.label,
                    color = if (active) VaaniqInk else VaaniqMuted,
                    fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Drawn nav icons (no emoji/glyphs, PLAN-V2 §1.3). */
@Composable
private fun NavIcon(tab: VaaniqTab, color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        when (tab) {
            VaaniqTab.HOME -> {
                val p = Path().apply {
                    moveTo(w * 0.5f, h * 0.12f); lineTo(w * 0.88f, h * 0.48f)
                    lineTo(w * 0.76f, h * 0.48f); lineTo(w * 0.76f, h * 0.88f)
                    lineTo(w * 0.24f, h * 0.88f); lineTo(w * 0.24f, h * 0.48f)
                    lineTo(w * 0.12f, h * 0.48f); close()
                }
                drawPath(p, color, style = Stroke(2.2f))
            }
            VaaniqTab.ACTIONS -> {
                val p = Path().apply {
                    moveTo(w * 0.56f, h * 0.06f); lineTo(w * 0.22f, h * 0.56f)
                    lineTo(w * 0.46f, h * 0.56f); lineTo(w * 0.40f, h * 0.94f)
                    lineTo(w * 0.80f, h * 0.42f); lineTo(w * 0.54f, h * 0.42f); close()
                }
                drawPath(p, color)
            }
            VaaniqTab.MEMORY -> {
                val pts = listOf(
                    Offset(w * 0.5f, h * 0.5f), Offset(w * 0.22f, h * 0.26f),
                    Offset(w * 0.78f, h * 0.26f), Offset(w * 0.26f, h * 0.78f),
                    Offset(w * 0.76f, h * 0.76f),
                )
                for (i in 1 until pts.size) drawLine(color, pts[0], pts[i], 1.8f)
                pts.forEach { drawCircle(color, 3.4f, it) }
            }
            VaaniqTab.HISTORY -> {
                drawCircle(color, w * 0.38f, Offset(w / 2, h / 2), style = Stroke(2.2f))
                drawLine(color, Offset(w / 2, h / 2), Offset(w / 2, h * 0.28f), 2.2f,
                    cap = StrokeCap.Round)
                drawLine(color, Offset(w / 2, h / 2), Offset(w * 0.68f, h * 0.58f), 2.2f,
                    cap = StrokeCap.Round)
            }
            VaaniqTab.SETTINGS -> {
                listOf(0.30f, 0.52f, 0.74f).forEachIndexed { i, y ->
                    drawLine(color, Offset(w * 0.14f, h * y), Offset(w * 0.86f, h * y), 2.2f,
                        cap = StrokeCap.Round)
                    val knobX = listOf(0.62f, 0.36f, 0.56f)[i]
                    drawCircle(color, 4f, Offset(w * knobX, h * y))
                }
            }
        }
    }
}
