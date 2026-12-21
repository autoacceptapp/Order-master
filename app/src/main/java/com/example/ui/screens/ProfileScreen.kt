package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stars
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.AccessStatus
import com.example.AppSettings
import com.example.LicenseManager
import com.example.auth.GoogleAuthManager
import com.example.ui.OrderMasterViewModel
import com.example.ui.components.AppVersionInfoCard
import com.example.ui.components.CockpitKpiTile
import com.example.ui.components.CockpitSectionHeader
import com.example.ui.components.CockpitStatusPill
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.LocalAppThemeMode
import com.example.ui.theme.OutfitFontFamily
import kotlinx.coroutines.launch

@Composable
fun ProfileScreen(
    viewModel: OrderMasterViewModel,
    onNavigateToReferAndEarn: () -> Unit = {},
    onNavigateToSubscription: () -> Unit = {},
    onNavigateToHelpSupport: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onTriggerGoogleSignIn: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    val userAuthState by GoogleAuthManager.userAuthState.collectAsState()
    val accessStatus by LicenseManager.accessStatus.collectAsState()
    val unlockedFeatures by LicenseManager.unlockedFeatures.collectAsState()
    val removeAdsExpiryMs by LicenseManager.removeAdsExpiryMs.collectAsState()
    val pointsBalance by LicenseManager.pointsBalance.collectAsState()
    val referralCode by LicenseManager.referralCode.collectAsState()
    val totalOrders by viewModel.totalOrdersCount.collectAsState()
    val acceptedOrders by viewModel.acceptedOrdersCount.collectAsState()

    val isAdsRemoved = remember(accessStatus, unlockedFeatures, removeAdsExpiryMs) { LicenseManager.isAdsRemoved() }
    val customProfileId = remember(userAuthState.isLoggedIn) { LicenseManager.resolveUserKey(context) }
    val isProOrTrial = (accessStatus as? AccessStatus.PassActive)?.passTier?.isProPass == true ||
        accessStatus is AccessStatus.TrialActive
    val acceptanceRateDisplay = if (totalOrders > 0) {
        "${((acceptedOrders.toFloat() / totalOrders.toFloat()) * 100).toInt()}%"
    } else "--"
    val passRatio = remember(totalOrders, acceptedOrders) {
        if (totalOrders > 0) (acceptedOrders.toFloat() / totalOrders.toFloat()).coerceIn(0f, 1f) else 0f
    }

    val currentThemeMode = LocalAppThemeMode.current
    val currentThemeId by AppSettings.themeModeFlow.collectAsState()
    val activeThemeId = currentThemeId.ifBlank { currentThemeMode.id }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("profile_screen_content"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Clean Identity Header Card (Avatar + Name + Email + PRO/FREE + Copy ID + Auth CTA)
        item {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = colors.surface,
                tonalElevation = 2.dp,
                border = BorderStroke(0.75.dp, colors.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("captain_profile_header")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(contentAlignment = Alignment.BottomEnd) {
                            Box(
                                modifier = Modifier
                                    .size(62.dp)
                                    .clip(CircleShape)
                                    .background(colors.primary.copy(alpha = 0.16f))
                                    .border(2.dp, colors.primary, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = "Captain Avatar",
                                    tint = colors.primary,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                            if (isProOrTrial) {
                                Surface(
                                    shape = CircleShape,
                                    color = colors.secondary,
                                    modifier = Modifier.size(20.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Verified,
                                            contentDescription = "Pro",
                                            tint = colors.onSecondary,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (userAuthState.isLoggedIn) {
                                        userAuthState.userName?.takeIf { it.isNotBlank() } ?: "Captain"
                                    } else {
                                        "Guest Captain"
                                    },
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontFamily = OutfitFontFamily,
                                        fontWeight = FontWeight.Black,
                                        color = colors.onSurface
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                CockpitStatusPill(
                                    text = if (isProOrTrial) "PRO" else "FREE",
                                    color = if (isProOrTrial) colors.secondary else colors.primary
                                )
                            }
                            Text(
                                text = when {
                                    userAuthState.isLoggedIn && !userAuthState.userEmail.isNullOrBlank() -> userAuthState.userEmail.orEmpty()
                                    else -> "Sign in to sync pass & points"
                                },
                                style = MaterialTheme.typography.bodySmall.copy(color = colors.onSurfaceVariant),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Copyable Captain ID Pill + Google Sign-In / Sign Out Button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_google_auth_card"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.surfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    if (clipboard != null) {
                                        clipboard.setPrimaryClip(ClipData.newPlainText("Captain ID", customProfileId))
                                        Toast.makeText(context, "Captain ID copied", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "Clipboard unavailable", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .testTag("profile_custom_id_card")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "ID: ${customProfileId.take(10).uppercase()}",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.onSurface
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("user_uid_text")
                                )
                                IconButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        if (clipboard != null) {
                                            clipboard.setPrimaryClip(ClipData.newPlainText("Captain ID", customProfileId))
                                            Toast.makeText(context, "Captain ID copied", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, "Clipboard unavailable", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("copy_uid_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Copy Captain ID",
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }

                        if (userAuthState.isLoggedIn) {
                            OutlinedButton(
                                onClick = {
                                    coroutineScope.launch {
                                        GoogleAuthManager.signOut(context)
                                        Toast.makeText(context, "Signed out", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("profile_sign_out_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Logout,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Sign Out", maxLines = 1, softWrap = false)
                            }
                        } else {
                            Button(
                                onClick = onTriggerGoogleSignIn,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.primary,
                                    contentColor = colors.onPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("profile_sign_in_with_google_button")
                            ) {
                                Text(
                                    text = "Sign In",
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontFamily = OutfitFontFamily,
                                        fontWeight = FontWeight.ExtraBold
                                    ),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. 3-Theme Riding Selector (Volt / Daylight / Fintech)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CockpitSectionHeader(title = "RIDING THEME")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_theme_selector_row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppThemeMode.entries.forEach { mode ->
                        val selected = activeThemeId == mode.id
                        val swatchColor = when (mode) {
                            AppThemeMode.CAPTAIN_VOLT -> Color(0xFFFACC15)
                            AppThemeMode.DAYLIGHT_RIDER -> Color(0xFF1D4ED8)
                            AppThemeMode.MINIMAL_FINTECH -> Color(0xFFA3E635)
                        }
                        val swatchBg = when (mode) {
                            AppThemeMode.CAPTAIN_VOLT -> Color(0xFF000000)
                            AppThemeMode.DAYLIGHT_RIDER -> Color(0xFFF8FAFC)
                            AppThemeMode.MINIMAL_FINTECH -> Color(0xFF0E0F11)
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (selected) colors.primary.copy(alpha = 0.14f) else colors.surface,
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 0.75.dp,
                                color = if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 64.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    AppSettings.setThemeMode(context, mode.id)
                                    Toast.makeText(context, "${mode.label} applied", Toast.LENGTH_SHORT).show()
                                }
                                .testTag("theme_option_${mode.id}")
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(swatchBg)
                                        .border(3.dp, swatchColor, CircleShape)
                                )
                                Text(
                                    text = mode.label.substringBefore(" "),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = OutfitFontFamily,
                                        fontWeight = if (selected) FontWeight.Black else FontWeight.SemiBold,
                                        color = colors.onSurface
                                    ),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Single Clean Grouped Menu Card (hairline dividers)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CockpitSectionHeader(title = "ACCOUNT & TOOLS")
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = colors.surface,
                    tonalElevation = 1.dp,
                    border = BorderStroke(0.75.dp, colors.outlineVariant.copy(alpha = 0.30f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        AccountMenuRow(
                            icon = Icons.Default.CardGiftcard,
                            iconTint = colors.primary,
                            title = "Pass & Points Store",
                            subtitle = when (val s = accessStatus) {
                                is AccessStatus.PassActive -> "${s.passTier.title} • ${s.formattedRemaining}"
                                is AccessStatus.TrialActive -> "Trial • ${s.formattedRemaining} left"
                                else -> "$pointsBalance Pts available" + if (isAdsRemoved) " • Ad Free" else ""
                            },
                            badgeText = "$pointsBalance PTS",
                            onClick = onNavigateToSubscription,
                            modifier = Modifier.testTag("profile_subscription_card"),
                            badgeModifier = Modifier.testTag("profile_manage_subscription_button")
                        )
                        MenuDivider()
                        AccountMenuRow(
                            icon = Icons.Default.Settings,
                            iconTint = colors.tertiary,
                            title = "Permissions & Setup",
                            subtitle = "Accessibility, Overlay, Battery health",
                            onClick = onNavigateToSettings,
                            modifier = Modifier.testTag("profile_settings_card")
                        )
                        MenuDivider()
                        AccountMenuRow(
                            icon = Icons.Default.Stars,
                            iconTint = colors.secondary,
                            title = "Refer & Earn",
                            subtitle = "Code: ${referralCode.orEmpty().ifBlank { "TAP" }} • +20 Pts per friend",
                            onClick = onNavigateToReferAndEarn,
                            modifier = Modifier.testTag("profile_refer_and_earn_card")
                        )
                        MenuDivider()
                        AccountMenuRow(
                            icon = Icons.Default.SupportAgent,
                            iconTint = colors.primary,
                            title = "Help & Support",
                            subtitle = "Auto health-check & ticket support",
                            onClick = onNavigateToHelpSupport,
                            modifier = Modifier.testTag("profile_help_support_card")
                        )
                    }
                }
            }
        }

        // 4. Compact Performance Strip
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = colors.surface,
                tonalElevation = 1.dp,
                border = BorderStroke(0.75.dp, colors.outlineVariant.copy(alpha = 0.30f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("performance_stats_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CockpitKpiTile(
                            value = "$totalOrders",
                            label = "Seen",
                            accentColor = colors.tertiary,
                            modifier = Modifier.weight(1f)
                        )
                        CockpitKpiTile(
                            value = "$acceptedOrders",
                            label = "Accepted",
                            accentColor = colors.secondary,
                            modifier = Modifier.weight(1f)
                        )
                        CockpitKpiTile(
                            value = acceptanceRateDisplay,
                            label = "Rate",
                            accentColor = colors.primary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    LinearProgressIndicator(
                        progress = { passRatio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = colors.secondary,
                        trackColor = colors.surfaceVariant
                    )
                }
            }
        }

        // 5. App Version Card
        item {
            AppVersionInfoCard(modifier = Modifier.testTag("app_version_card"))
        }

        item { Spacer(modifier = Modifier.height(10.dp)) }
    }
}

@Composable
private fun AccountMenuRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    badgeModifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconTint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = iconTint,
                modifier = Modifier.size(21.dp)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = OutfitFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = colors.onSurfaceVariant,
                    fontSize = 11.5.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (badgeText != null) {
            CockpitStatusPill(
                text = badgeText,
                color = iconTint,
                modifier = badgeModifier
            )
        }
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = colors.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun MenuDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        modifier = Modifier.padding(start = 70.dp, end = 16.dp)
    )
}
