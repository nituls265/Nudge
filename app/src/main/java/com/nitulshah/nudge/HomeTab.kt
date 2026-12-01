package com.nitulshah.nudge

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

// ── HomeTab ───────────────────────────────────────────────────────────────────

@Composable
fun HomeTab(vm: ScrollViewModel, onSettingsClick: () -> Unit) {
    // ── State collection — only what HomeTab actually needs ───────────────────
    // Each collectAsState() subscribes to exactly one StateFlow.
    // SharingStarted.WhileSubscribed(5000) in the VM means flows stop after
    // 5 s with no subscribers, so switching to the History tab incurs no
    // battery cost for data this screen no longer needs.
    val wellnessScore    by vm.wellnessScore.collectAsState()
    val scoreTrendLabel  by vm.scoreTrendLabel.collectAsState()
    val overallAverage   by vm.overallAverage.collectAsState()
    val overallDelta     by vm.overallDelta.collectAsState()
    val totalScrollCount by vm.totalScrollCount.collectAsState()
    val scrollCount      by vm.scrollCount.collectAsState()
    val laptopCount      by vm.laptopCount.collectAsState()
    val unlockCount      by vm.unlockCount.collectAsState()
    val screenTimeMin    by vm.todayScreenTimeMin.collectAsState()

    // Permissions live in system settings, so re-check every time the app comes
    // back to the foreground (e.g. after the user flips the switch and returns).
    val context = LocalContext.current
    val mode by TrackingState.mode.collectAsState()
    val feedTimeMin by vm.feedTimeMin.collectAsState()
    val trackingPrefs = remember { TrackingPrefs(context) }
    val accessibilityOn = rememberOnResume {
        isAccessibilityServiceEnabled(context, MyAccessibilityService::class.java)
    }
    val usageGranted = rememberOnResume { UsageAccess.isGranted(context) }
    val pausedByNudge = rememberOnResume { trackingPrefs.pausedByNudge }
    // Standard mode needs no accessibility service; Precision needs it switched on.
    val trackingEnabled = when (mode) {
        TrackingMode.STANDARD  -> true
        TrackingMode.PRECISION -> accessibilityOn
        null                   -> false
    }
    val overlayAllowed = rememberOnResume { Settings.canDrawOverlays(context) }
    var noticeDismissed by remember { mutableStateOf(trackingPrefs.legacyNoticeDismissed) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(24.dp))

        // Header
        ScreenHeader(onSettingsClick = onSettingsClick)

        Spacer(Modifier.height(32.dp))

        // Nothing is tracked until the user picks how Nudge should track.
        if (mode == null) {
            ModeChooserCard { TrackingModeController.choose(context, it) }
            Spacer(Modifier.height(40.dp))
            return@Column
        }

        // ── Setup: nothing is counted until tracking is on ────────────────────
        // Without it there's no data, and a score would just be the all-defaults
        // 100, so the setup card takes the score's place.
        if (!trackingEnabled) {
            if (pausedByNudge) {
                PausedCard(
                    context      = context,
                    pausedFor    = trackingPrefs.pausedForPackage
                        ?.let { NotificationHelper.appLabel(context, it) },
                    usageGranted = usageGranted
                )
            } else {
                TrackingSetupCard(context = context, overlayAllowed = overlayAllowed)
            }
        } else {
            // ── Hero: score ring ──────────────────────────────────────────────
            // Shown from day one. Parts of the score that need history (scroll
            // volume vs. the 7-day average, first-unlock consistency) fall back
            // to neutral credit until that history exists — see WellnessCalculator.
            ScoreRingHero(
                score          = wellnessScore,
                trendLabel     = scoreTrendLabel,
                overallAverage = overallAverage,
                overallDelta   = overallDelta
            )
        }

        // Standard mode: usage access only adds feed-app time.
        if (mode == TrackingMode.STANDARD && !usageGranted) {
            Spacer(Modifier.height(16.dp))
            UsageAccessCard(context)
        }

        // Precision without conflict pausing (for example people who set up before modes
        // existed): one-time heads-up about banking apps.
        if (mode == TrackingMode.PRECISION && accessibilityOn &&
            !trackingPrefs.pauseForConflicts && !noticeDismissed
        ) {
            Spacer(Modifier.height(16.dp))
            BankingNoticeCard(
                onTurnOn = {
                    TrackingModeController.setPauseForConflicts(context, true)
                    noticeDismissed = true
                    trackingPrefs.legacyNoticeDismissed = true
                },
                onDismiss = {
                    noticeDismissed = true
                    trackingPrefs.legacyNoticeDismissed = true
                }
            )
        }

        // ── Today vs. 30-day average — where today's dot sits against the
        // slow-moving baseline it's meant to nudge up. ─────────────────────────
        if (trackingEnabled && overallAverage != null) {
            Spacer(Modifier.height(16.dp))
            TierScaleBar(currentScore = wellnessScore.total, averageScore = overallAverage)
        }

        Spacer(Modifier.height(24.dp))

        // ── Compact metric strip ──────────────────────────────────────────────
        CompactMetricStrip(
            totalScrolls  = totalScrollCount,
            phoneScrolls  = scrollCount,
            laptopScrolls = laptopCount,
            unlocks       = unlockCount,
            screenTimeMin = screenTimeMin,
            scrollsTracked = mode != TrackingMode.STANDARD,
            feedTimeMin   = feedTimeMin
        )

        Spacer(Modifier.height(24.dp))
        HorizontalDivider(color = Slate800)
        Spacer(Modifier.height(20.dp))

        // ── Score drivers (always visible — never hidden behind an expand) ────
        if (trackingEnabled) SubMetricBarsSection(score = wellnessScore)

        Spacer(Modifier.height(40.dp))
    }
}

// ── Permission helpers ────────────────────────────────────────────────────────

/** [check] evaluated now and again on every ON_RESUME. */
@Composable
private fun rememberOnResume(check: () -> Boolean): Boolean {
    var value by remember { mutableStateOf(check()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) value = check()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return value
}

// ── Tracking setup card (shown instead of the score until tracking is on) ─────

@Composable
private fun TrackingSetupCard(context: Context, overlayAllowed: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape    = RoundedCornerShape(18.dp),
        colors   = CardDefaults.cardColors(containerColor = Slate800)
    ) {
        Column(
            modifier            = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Turn on scroll tracking",
                style      = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color      = MaterialTheme.colorScheme.onBackground
            )
            Text(
                "Nudge counts scrolls and unlocks with an Android accessibility service. " +
                    "Nothing is tracked, and there's no score, until it's on.",
                style      = MaterialTheme.typography.bodySmall,
                color      = Slate400
            )
            Button(
                onClick  = {
                    context.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                shape    = RoundedCornerShape(14.dp)
            ) {
                Text("Open accessibility settings")
            }
            Text(
                "Find Nudge under Downloaded apps (or Installed apps) and switch it on.",
                style      = MaterialTheme.typography.bodySmall,
                color      = Slate500
            )

            // Android 13+ blocks accessibility for apps installed outside an app
            // store (GitHub APK) until "Allow restricted settings" is chosen.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                HorizontalDivider(color = Slate700)
                Text(
                    "Is Nudge greyed out or showing \"Restricted setting\"? Open App info, " +
                        "tap the ⋮ menu, choose Allow restricted settings, then try again.",
                    style      = MaterialTheme.typography.bodySmall,
                    color      = Slate400
                )
                OutlinedButton(
                    onClick  = {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape    = RoundedCornerShape(14.dp)
                ) {
                    Text("Open app info")
                }
            }

            // Optional: only the floating bubble needs this, not counting.
            if (!overlayAllowed) {
                HorizontalDivider(color = Slate700)
                Text(
                    "Optional: allow Display over other apps to show the floating scroll-count bubble.",
                    style      = MaterialTheme.typography.bodySmall,
                    color      = Slate400
                )
                OutlinedButton(
                    onClick  = {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape    = RoundedCornerShape(14.dp)
                ) {
                    Text("Allow display over other apps")
                }
            }
        }
    }
}

// ── Score ring hero ───────────────────────────────────────────────────────────

@Composable
private fun ScoreRingHero(
    score: WellnessScore,
    trendLabel: String,
    overallAverage: Int? = null,
    overallDelta: Int? = null
) {
    val tierColor = Color(score.tier.colorHex)

    // Animate both the arc sweep and the numeric label so they move together
    val animatedScore by animateFloatAsState(
        targetValue   = score.total.toFloat(),
        animationSpec = tween(durationMillis = 900),
        label         = "ring_score"
    )

    Column(horizontalAlignment = Alignment.CenterHorizontally) {

        // ── Ring ──────────────────────────────────────────────────────────────
        Box(
            modifier         = Modifier.size(140.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(140.dp)) {
                val sw  = 11.dp.toPx()
                val r   = (size.minDimension - sw) / 2f
                val tl  = Offset((size.width  - r * 2) / 2f, (size.height - r * 2) / 2f)
                val arc = Size(r * 2, r * 2)

                // Track (empty arc)
                drawArc(
                    color      = Slate900,
                    startAngle = 135f, sweepAngle = 270f,
                    useCenter  = false,
                    style      = Stroke(sw, cap = StrokeCap.Round),
                    topLeft    = tl, size = arc
                )
                // Filled arc — colour comes from tier
                drawArc(
                    color      = tierColor,
                    startAngle = 135f,
                    sweepAngle = 270f * (animatedScore / 100f).coerceIn(0f, 1f),
                    useCenter  = false,
                    style      = Stroke(sw, cap = StrokeCap.Round),
                    topLeft    = tl, size = arc
                )
            }

            // Tier icon + numeric score inside the ring
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                TierIcon(tier = score.tier, tint = tierColor, size = 24.dp)
                Text(
                    animatedScore.toInt().toString(),
                    style         = MaterialTheme.typography.headlineLarge,
                    fontWeight    = FontWeight.ExtraBold,
                    color         = tierColor,
                    letterSpacing = (-1).sp
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // ── Tier label + "Best in X days" badge ──────────────────────────────
        // The badge is a bonus, not a message competing for the same reading
        // priority as the tier or the nudge below — so it rides inline as a
        // small pill instead of claiming its own line.
        Row(
            verticalAlignment     = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                score.tier.label,
                style      = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color      = tierColor
            )
            if (trendLabel.isNotEmpty()) {
                Row(
                    verticalAlignment     = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier
                        .background(Slate800, RoundedCornerShape(20.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Icon(
                        imageVector        = Icons.Outlined.TrendingUp,
                        contentDescription = null,
                        tint               = Slate400,
                        modifier           = Modifier.size(14.dp)
                    )
                    Text(
                        trendLabel,
                        style      = MaterialTheme.typography.labelMedium,
                        color      = Slate400,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // ── Next-tier nudge — the one thing to actually read: what to do
        // today. Bold and tier-coloured so it's the single point of colour
        // emphasis in this block. ─────────────────────────────────────────────
        val nudge = nextTierNudge(score.total)
        Text(
            nudge.text,
            style      = MaterialTheme.typography.titleSmall,
            color      = nudge.nudgeColor,
            fontWeight = FontWeight.Bold,
            textAlign  = TextAlign.Center
        )

        // ── Today vs. 30-day average — quiet supporting context, one muted
        // colour for the whole line so it never competes with the nudge. ────
        if (overallAverage != null && overallDelta != null) {
            Spacer(Modifier.height(4.dp))
            val aboveAvg = overallDelta >= 0
            val signed   = if (aboveAvg) "+$overallDelta" else "$overallDelta"
            Text(
                "$signed ${if (aboveAvg) "above" else "below"} your 30-day avg ($overallAverage)",
                style = MaterialTheme.typography.labelMedium,
                color = Slate500
            )
        }
    }
}

// ── Compact metric strip ──────────────────────────────────────────────────────

@Composable
private fun CompactMetricStrip(
    totalScrolls: Int,
    phoneScrolls: Int,
    laptopScrolls: Int,
    unlocks: Int,
    screenTimeMin: Int,
    scrollsTracked: Boolean = true,
    feedTimeMin: Int = 0
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape    = RoundedCornerShape(18.dp),
        colors   = CardDefaults.cardColors(containerColor = Slate800)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment     = Alignment.CenterVertically
        ) {
            if (scrollsTracked) {
                // Scrolls — show phone + laptop split when laptop is synced
                val scrollValue = if (laptopScrolls > 0)
                    "📱$phoneScrolls+💻$laptopScrolls"
                else
                    totalScrolls.toString()
                MetricPill(label = "Scrolls",     value = scrollValue,                       color = MetricScrolls)
            } else {
                // Standard mode doesn't count scrolls; time in feed apps takes the slot.
                MetricPill(label = "Feed time",   value = formatTotalMinutes(feedTimeMin),   color = MetricScrolls)
            }

            // Thin divider
            Box(modifier = Modifier.width(1.dp).height(30.dp).background(Slate700))

            MetricPill(label = "Unlocks",     value = unlocks.toString(),                color = MetricUnlocks)

            Box(modifier = Modifier.width(1.dp).height(30.dp).background(Slate700))

            MetricPill(label = "Screen Time", value = formatTotalMinutes(screenTimeMin), color = MetricTime)
        }
    }
}

// MetricPill v2: value in neutral primary text (calm data, not status).
// Category keyed by a small muted dot beside the label — much quieter than
// a fully-coloured value, so metrics never compete with tier/score hues.
@Composable
private fun MetricPill(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            style      = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold,
            color      = MaterialTheme.colorScheme.onBackground,
            maxLines   = 1
        )
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment     = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(modifier = Modifier.size(6.dp).background(color, androidx.compose.foundation.shape.CircleShape))
            Text(
                label,
                style    = MaterialTheme.typography.labelMedium,
                color    = Slate400,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

// ── Sub-metric bars (always visible — no expand/collapse) ─────────────────────

@Composable
private fun SubMetricBarsSection(score: WellnessScore) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            "SCORE DRIVERS",
            style         = MaterialTheme.typography.labelMedium,
            color         = Slate400,
            fontWeight    = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )

        Spacer(Modifier.height(14.dp))

        // Each bar is coloured by its own % of max, on the same tier scale as
        // the overall score (see ScoreComponent), so good vs. weak drivers read
        // at a glance.
        // Scroll volume compares today against a full 7-day average; until that
        // exists the calculator gives neutral credit, so label it as such
        // rather than let the bar read as a real judgement.
        // Components that depend on scrolls are -1 in Standard mode: leave them out.
        if (score.scrollVolume >= 0) {
            ScoreComponent(
                "Scroll Volume", score.scrollVolume, 30,
                subLabel = if (score.baselineScrolls == 0) "Learning your baseline (needs 7 days)" else null
            )
        }
        ScoreComponent("Session Length",   score.sessionBehaviour, 20)
        ScoreComponent("Unlock Frequency", score.unlockFrequency,  15)
        ScoreComponent("Time Hygiene",     score.timeHygiene,      20)
        if (score.appQuality >= 0) ScoreComponent("App Quality",      score.appQuality,       15)

        // Flagged apps callout — only visible when relevant
        if (score.flaggedApps.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlaggedAppCallout(apps = score.flaggedApps)
        }
    }
}

// ── Flagged app callout ───────────────────────────────────────────────────────

@Composable
private fun FlaggedAppCallout(apps: List<String>) {
    val orange = Color(0xFFF97316)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Slate900, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment     = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector        = Icons.Outlined.Warning,
            contentDescription = null,
            tint               = Orange,
            modifier           = Modifier.size(16.dp)
        )
        Text(
            "App quality reduced by",
            style    = MaterialTheme.typography.labelMedium,
            color    = Slate400,
            modifier = Modifier.weight(1f)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier              = Modifier.horizontalScroll(rememberScrollState())
        ) {
            apps.forEach { app ->
                Text(
                    app,
                    style      = MaterialTheme.typography.labelMedium,
                    color      = orange,
                    fontWeight = FontWeight.SemiBold,
                    modifier   = Modifier
                        .background(orange.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }
    }
}
