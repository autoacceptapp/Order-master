package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.example.AppSettings
import com.example.TTSManager
import com.example.ui.components.AppTutorialGuideDialog
import com.example.ui.theme.PrimaryEmerald
import java.util.Locale

private data class OnboardingLanguageOption(
    val code: String,
    val title: String,
    val subtitle: String,
    val badge: String? = null
)

private val ONBOARDING_LANGUAGE_OPTIONS = listOf(
    OnboardingLanguageOption(
        code = "hinglish",
        title = "Hinglish (Aasan Bhasha)",
        subtitle = "Hindi + English — Samajhne me sabse aasan",
        badge = "BEST"
    ),
    OnboardingLanguageOption(
        code = "hi",
        title = "हिन्दी (Hindi)",
        subtitle = "सरल हिंदी भाषा और आवाज़"
    ),
    OnboardingLanguageOption(
        code = "gu",
        title = "ગુજરાતી (Gujarati)",
        subtitle = "સરળ ગુજરાતી ભાષા અને અવાજ"
    ),
    OnboardingLanguageOption(
        code = "mr",
        title = "मराठी (Marathi)",
        subtitle = "सोप्या मराठीत माहिती आणि आवाज"
    ),
    OnboardingLanguageOption(
        code = "en",
        title = "English",
        subtitle = "Simple everyday English"
    )
)

@Composable
fun OnboardingScreen(
    onFinish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val initialCode = remember {
        val current = AppSettings.getAppLanguage(context).lowercase(Locale.ROOT)
        if (ONBOARDING_LANGUAGE_OPTIONS.any { it.code == current }) current else "hinglish"
    }
    var selectedCode by remember { mutableStateOf(initialCode) }
    var showDemoGuide by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            TTSManager.stop()
        }
    }

    val completeOnboarding: () -> Unit = {
        TTSManager.stop()
        AppSettings.setVoiceLanguage(context, selectedCode)
        AppSettings.setAppLanguage(context, selectedCode)
        AppSettings.setHomeTutorialCompleted(context, true)
        AppSettings.setOnboardingCompleted(context, true)
        onFinish()
    }

    BackHandler(enabled = true) {
        if (showDemoGuide) {
            showDemoGuide = false
        } else {
            completeOnboarding()
        }
    }

    Surface(
        modifier = modifier
            .fillMaxSize()
            .testTag("onboarding_screen"),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            PrimaryEmerald.copy(alpha = 0.11f),
                            MaterialTheme.colorScheme.background,
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Scrollable Language Selector Area
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(6.dp))

                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.5.dp, PrimaryEmerald.copy(alpha = 0.45f)),
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(64.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.background(
                            Brush.radialGradient(
                                listOf(PrimaryEmerald.copy(alpha = 0.25f), Color.Transparent)
                            )
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Translate,
                            contentDescription = "Choose Language",
                            tint = PrimaryEmerald,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = PrimaryEmerald.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, PrimaryEmerald.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = "ORDER MASTER • CAPTAIN COCKPIT",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.2.sp
                        ),
                        color = PrimaryEmerald,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Apni Bhasha Chunein",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.ExtraBold
                    ),
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Jo bhasha aapko sabse aasan lage uspe tap karein.\nApp aur voice alerts usi bhasha me chalenge.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(14.dp))

                // 3-Step Visual Preview Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "1" to "Permissions",
                        "2" to "Smart Rules",
                        "3" to "Auto-Accept"
                    ).forEach { (stepNum, stepLabel) ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = PrimaryEmerald.copy(alpha = 0.18f),
                                    modifier = Modifier.size(20.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = stepNum,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontWeight = FontWeight.Black,
                                                fontSize = 10.sp
                                            ),
                                            color = PrimaryEmerald
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = stepLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Prominent 48dp+ Sunke Samjho Audio Guide Button
                FilledTonalButton(
                    onClick = {
                        AppSettings.setVoiceLanguage(context, selectedCode)
                        AppSettings.setAppLanguage(context, selectedCode)
                        val guideSpeech = when (selectedCode) {
                            "en" -> "Welcome to Order Master. Pick your language below, then tap Start to enable auto ride checks."
                            "hi" -> "ऑर्डर मास्टर में आपका स्वागत है। नीचे अपनी भाषा चुनें और शुरू करें बटन दबाएं।"
                            "gu" -> "ઓર્ડર માસ્ટરમાં આપનું સ્વાગત છે. નીચે તમારી ભાષા પસંદ કરો અને શરૂ કરો બટન દબાવો."
                            "mr" -> "ऑर्डर मास्टरमध्ये तुमचे स्वागत आहे. खाली तुमची भाषा निवडा आणि सुरू करा बटण दाबा."
                            else -> "Order Master me aapka swagat hai. Neeche apni bhasha chunein aur Shuru Karein button dabayein."
                        }
                        TTSManager.speakGuide(context, guideSpeech, flush = true)
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("onboarding_audio_guide_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.VolumeUp,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when (selectedCode) {
                            "en" -> "Listen Audio Guide"
                            "hi" -> "सुनके समझें (Listen)"
                            "gu" -> "સાંભળીને સમજો (Listen)"
                            "mr" -> "ऐकून समजून घ्या (Listen)"
                            else -> "Sunke Samjho (Listen)"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ONBOARDING_LANGUAGE_OPTIONS.forEach { option ->
                        val isSelected = selectedCode == option.code
                        val cardContainer by animateColorAsState(
                            targetValue = if (isSelected) {
                                PrimaryEmerald.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            label = "lang_bg_${option.code}"
                        )
                        val borderColor by animateColorAsState(
                            targetValue = if (isSelected) {
                                PrimaryEmerald
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)
                            },
                            label = "lang_border_${option.code}"
                        )

                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = cardContainer),
                            border = BorderStroke(if (isSelected) 1.75.dp else 1.dp, borderColor),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    selectedCode = option.code
                                    AppSettings.setVoiceLanguage(context, option.code)
                                    AppSettings.setAppLanguage(context, option.code)
                                    TTSManager.speakGreeting(context, option.code)
                                }
                                .testTag("onboarding_lang_${option.code}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = option.title,
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (option.badge != null) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.primary
                                            ) {
                                                Text(
                                                    text = option.badge,
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontWeight = FontWeight.ExtraBold,
                                                        fontSize = 10.sp
                                                    ),
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = option.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    IconButton(
                                        onClick = {
                                            selectedCode = option.code
                                            AppSettings.setVoiceLanguage(context, option.code)
                                            AppSettings.setAppLanguage(context, option.code)
                                            TTSManager.speakGreeting(context, option.code)
                                        },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.VolumeUp,
                                            contentDescription = "Sunke dekhein ${option.title}",
                                            tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
            }

            // Bottom Action Bar: Interactive Demo + Primary Start CTA
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            AppSettings.setVoiceLanguage(context, selectedCode)
                            AppSettings.setAppLanguage(context, selectedCode)
                            showDemoGuide = true
                        },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_demo_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayCircleOutline,
                            contentDescription = null,
                            tint = PrimaryEmerald,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when (selectedCode) {
                                "en" -> "Watch Interactive Demo"
                                "hi" -> "वीडियो / लाइव डेमो देखें"
                                "gu" -> "લાઇવ ડેમો જુઓ"
                                "mr" -> "लाइव्ह डेमो पहा"
                                else -> "Live Demo Dekhein"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                        )
                    }

                    Button(
                        onClick = completeOnboarding,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .testTag("onboarding_start_btn")
                    ) {
                        Text(
                            text = when (selectedCode) {
                                "en" -> "Start Cockpit"
                                "hi" -> "शुरू करें (Start App)"
                                "gu" -> "શરૂ કરો (Start App)"
                                "mr" -> "सुरू करा (Start App)"
                                else -> "Shuru Karein (Start App)"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    if (showDemoGuide) {
        AppTutorialGuideDialog(
            initialStep = 0,
            onDismiss = { showDemoGuide = false }
        )
    }
}
