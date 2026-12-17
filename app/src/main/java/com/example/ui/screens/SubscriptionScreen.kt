package com.example.ui.screens

import android.app.Activity
import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.example.AccessStatus
import com.example.DeviceUtils
import com.example.GlobalAdminManager
import com.example.LicenseManager
import com.example.PassManager
import com.example.PassTier
import com.example.R
import com.example.RewardedAdManager
import com.example.auth.GoogleAuthManager
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import com.example.ui.components.CockpitSectionHeader
import com.example.ui.components.CockpitStatusPill
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberBright
import com.example.ui.theme.CardGlassSurface
import com.example.ui.theme.DarkElevatedSurface
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.PrimaryEmerald
import com.example.ui.theme.SurfaceStroke

/**
 * SubscriptionScreen - Captain Store, Pass Management & Smart Dynamic Buttons.
 *
 * Requirements:
 * 1. Points Recharge completely removed (no top-up dialogs).
 * 2. Pricing & Conversion:
 *    - Daily: ₹9 INR OR 100 Points (24 Hours)
 *    - Weekly: ₹49 INR OR 500 Points (7 Days)
 *    - Monthly: ₹179 INR OR 1500 Points (28 Days)
 * 3. Smart Button UI Logic:
 *    - userPoints >= pass.pointsCost:
 *      * Primary: "Buy with X Points"
 *      * Secondary: "Or Pay ₹X via UPI"
 *    - userPoints < pass.pointsCost:
 *      * Primary: "Pay ₹X via UPI"
 *      * Status: "X Points Required (You have Y pts)"
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionScreen(
    onNavigateBack: () -> Unit,
    onTriggerGoogleSignIn: () -> Unit,
    onNavigateToPaymentVerification: (PassTier?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val accessStatus by LicenseManager.accessStatus.collectAsState()
    val unlockedFeatures by LicenseManager.unlockedFeatures.collectAsState()
    val removeAdsExpiryMs by LicenseManager.removeAdsExpiryMs.collectAsState()
    val isAdsRemoved = remember(accessStatus, unlockedFeatures, removeAdsExpiryMs) { LicenseManager.isAdsRemoved() }
    val pointsBalance by LicenseManager.pointsBalance.collectAsState()
    val userAuthState by GoogleAuthManager.userAuthState.collectAsState()
    val isPaymentSystemActive by GlobalAdminManager.isPaymentSystemActive.collectAsState()
    val paymentConfig by com.example.data.repository.AppConfigRepository.currentPaymentConfig.collectAsState()

    var selectedPassForPointsPurchase by remember { mutableStateOf<PassTier?>(null) }
    var selectedPassForUpiPayment by remember { mutableStateOf<PassTier?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isProcessing by remember { mutableStateOf(false) }
    var isClaimingReward by remember { mutableStateOf(false) }

    val hardwareId = remember { com.example.HardwareIdManager.getPermanentHardwareId(context) }

    BackHandler(onBack = onNavigateBack)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("subscription_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Navigate Back"
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "Mera Pass & Points",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Points Badlein ya UPI Se Pass Lein",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    // Points Balance Pill in TopAppBar (Read-only badge)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = AmberAccent.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .testTag("top_bar_points_pill")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccountBalanceWallet,
                                contentDescription = null,
                                tint = AmberAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "$pointsBalance Pts",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. User Account & Wallet Summary Card
            item {
                WalletHeaderCard(
                    pointsBalance = pointsBalance,
                    isLoggedIn = userAuthState.isLoggedIn,
                    userName = userAuthState.userName,
                    userEmail = userAuthState.userEmail,
                    onSignIn = onTriggerGoogleSignIn
                )
            }

            // 2. Access / Trial Status Banner
            item {
                AccessStatusBanner(
                    accessStatus = accessStatus,
                    hardwareId = hardwareId,
                    isAdsRemoved = isAdsRemoved,
                    removeAdsExpiryMs = removeAdsExpiryMs
                )
            }

            // 3. Earn Free Points (Rewarded Ad) Card
            item {
                EarnFreePointsCard(
                    isLoggedIn = userAuthState.isLoggedIn,
                    onTriggerGoogleSignIn = onTriggerGoogleSignIn,
                    onRewardEarned = {
                        if (isClaimingReward) return@EarnFreePointsCard
                        isClaimingReward = true
                        coroutineScope.launch {
                            try {
                                Toast.makeText(context, "Video completed! Claiming 5 Points...", Toast.LENGTH_SHORT).show()
                                val res = LicenseManager.claimAdReward()
                                res.fold(
                                    onSuccess = { newBal ->
                                        Toast.makeText(
                                            context,
                                            "🎉 5 Points claimed successfully! New Balance: $newBal pts",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    },
                                    onFailure = { err ->
                                        Toast.makeText(
                                            context,
                                            "Failed to add points: ${err.message ?: "Unknown error"}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                )
                            } finally {
                                isClaimingReward = false
                            }
                        }
                    }
                )
            }

            // 3.5 Prominent Payment System Offline Maintenance Notice Card
            if (!isPaymentSystemActive) {
                item {
                    PaymentSystemOfflineNoticeCard()
                }
            }

            // 4. Section Title: Choose a Pass
            item {
                CockpitSectionHeader(
                    title = "AVAILABLE PASSES",
                    trailing = {
                        CockpitStatusPill(
                            text = if (isPaymentSystemActive) "UPI + POINTS" else "MAINTENANCE",
                            color = if (isPaymentSystemActive) PrimaryEmerald else MaterialTheme.colorScheme.error
                        )
                    }
                )
            }

            // 4. Pass Cards (Daily, Weekly, Monthly, Remove Ads) with Smart Dynamic Buttons
            PassTier.entries.forEach { tier ->
                item(key = "${tier.id}_${paymentConfig.dailyPriceInr}_${paymentConfig.weeklyPriceInr}_${paymentConfig.monthlyPriceInr}_${paymentConfig.removeAdsPriceInr}_${paymentConfig.dailyPoints}_${paymentConfig.weeklyPoints}_${paymentConfig.monthlyPoints}_${paymentConfig.removeAdsPoints}") {
                    PassCard(
                        passTier = tier,
                        pointsBalance = pointsBalance,
                        isProcessing = isProcessing,
                        isPaymentSystemActive = isPaymentSystemActive,
                        onBuyWithPoints = {
                            if (isPaymentSystemActive && pointsBalance >= tier.effectivePointsCost()) {
                                selectedPassForPointsPurchase = tier
                            }
                        },
                        onPayViaUpi = {
                            if (isPaymentSystemActive) {
                                selectedPassForUpiPayment = tier
                            }
                        }
                    )
                }
            }

            // 5. Automated 12-Digit UTR Verification Card (Hidden when payment system is offline)
            if (isPaymentSystemActive) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onNavigateToPaymentVerification(null) }
                            .testTag("verify_utr_entry_card"),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = DarkSurface
                        ),
                        border = BorderStroke(1.dp, PrimaryEmerald.copy(alpha = 0.45f)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = PrimaryEmerald.copy(alpha = 0.15f),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.FlashOn,
                                    contentDescription = null,
                                    tint = PrimaryEmerald,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Pehle Se UPI Payment Kar Di?",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                            )
                            Text(
                                text = "12-digit UTR daal kar turant pass chalu karein",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Button(
                            onClick = { onNavigateToPaymentVerification(null) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryEmerald),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Verify UTR", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                        }
                    }
                }
            }
        }
        }
    }

    // Confirm Pass Purchase with Points Dialog
    selectedPassForPointsPurchase?.let { tier ->
        val effectivePoints = remember(paymentConfig, tier) { tier.effectivePointsCost() }
        AlertDialog(
            onDismissRequest = { if (!isProcessing) selectedPassForPointsPurchase = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.WorkspacePremium,
                    contentDescription = null,
                    tint = PrimaryEmerald,
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(
                    text = "Confirm ${tier.title}",
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (tier == PassTier.REMOVE_ADS)
                            "Redeem your reward points to remove banner ads across the app (does not unlock filters or Pro automation):"
                        else
                            "Redeem your reward points to unlock Pro filters & unlimited auto-acceptance (banner ads require Remove Ads Pass):",
                        style = MaterialTheme.typography.bodyMedium
                    )

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Pass Cost:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("$effectivePoints Points", fontWeight = FontWeight.Bold, color = AmberAccent)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Current Balance:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("$pointsBalance Points", fontWeight = FontWeight.SemiBold)
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Balance After:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${pointsBalance - effectivePoints} Points", fontWeight = FontWeight.Bold, color = PrimaryEmerald)
                            }
                        }
                    }

                    Text(
                        text = "• Validity: ${tier.durationDays} Din\n• Pehle se chalu pass me din jud jayenge\n• Turant pass chalu ho jayega",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isProcessing) return@Button
                        isProcessing = true
                        coroutineScope.launch {
                            try {
                                val res = PassManager.activatePassWithPoints(context, tier)
                                if (res.isSuccess) {
                                    val successMsg = if (tier == PassTier.REMOVE_ADS) {
                                        "🎉 Remove Ads Pass Chalu! ${tier.durationDays} din ads nahi dikhenge."
                                    } else {
                                        "🎉 ${tier.title} Chalu Ho Gaya!"
                                    }
                                    Toast.makeText(context, successMsg, Toast.LENGTH_LONG).show()
                                } else {
                                    errorMessage = res.exceptionOrNull()?.message ?: "Points activation failed."
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                errorMessage = e.message ?: "Points activation failed."
                            } finally {
                                isProcessing = false
                                selectedPassForPointsPurchase = null
                            }
                        }
                    },
                    enabled = !isProcessing,
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryEmerald)
                ) {
                    if (isProcessing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("$effectivePoints Points Lagayein", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { selectedPassForPointsPurchase = null },
                    enabled = !isProcessing,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Rukhein")
                }
            }
        )
    }

    // Direct UPI Payment Dialog -> routes uniformly to Compose PaymentVerificationScreen with selected tier
    selectedPassForUpiPayment?.let { tier ->
        UpiPaymentDialog(
            passTier = tier,
            isProcessing = isProcessing,
            onDismiss = { if (!isProcessing) selectedPassForUpiPayment = null },
            onNavigateToPaymentVerification = {
                selectedPassForUpiPayment = null
                onNavigateToPaymentVerification(tier)
            },
            onLaunchUpi = {
                selectedPassForUpiPayment = null
                onNavigateToPaymentVerification(tier)
            },
            onSimulateSuccess = {
                selectedPassForUpiPayment = null
                onNavigateToPaymentVerification(tier)
            }
        )
    }

    // Error Alert Dialog
    errorMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { errorMessage = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = AmberAccent,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = {
                Text(text = "Notice", fontWeight = FontWeight.Bold)
            },
            text = {
                Text(text = msg, style = MaterialTheme.typography.bodyMedium)
            },
            confirmButton = {
                Button(onClick = { errorMessage = null }) {
                    Text("OK")
                }
            }
        )
    }
}

/**
 * 1. User Header & Points Wallet Status Card (Recharge option removed)
 */
@Composable
private fun WalletHeaderCard(
    pointsBalance: Int,
    isLoggedIn: Boolean,
    userName: String?,
    userEmail: String?,
    onSignIn: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subscription_wallet_card"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = DarkSurface
        ),
        border = BorderStroke(1.dp, SurfaceStroke),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            AmberAccent.copy(alpha = 0.08f),
                            Color.Transparent
                        )
                    )
                )
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // User Gmail Status Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (isLoggedIn) PrimaryEmerald.copy(alpha = 0.15f) else Color.White,
                        modifier = Modifier.size(42.dp),
                        shadowElevation = 1.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isLoggedIn) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = PrimaryEmerald,
                                    modifier = Modifier.size(24.dp)
                                )
                            } else {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_google_logo),
                                    contentDescription = "Google",
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                    Column {
                        Text(
                            text = if (isLoggedIn) (userName ?: "Captain Account") else "Guest Account",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (isLoggedIn) (userEmail ?: "Cloud Backup Chalu Hai") else "Pass save rakhne ke liye Google Sign In karein",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!isLoggedIn) {
                    FilledTonalButton(
                        onClick = onSignIn,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Sign In", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = PrimaryEmerald.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = "Cloud Synced",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = PrimaryEmerald
                            ),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // Wallet Points Display & System Rewards Information
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "MERA POINTS WALLET",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "$pointsBalance",
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Points",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = AmberAccent
                            ),
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = AmberAccent.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.35f))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CardGiftcard,
                            contentDescription = null,
                            tint = AmberBright,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Refer & Ads Se",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = AmberBright
                            )
                        )
                    }
                }
            }
        }
        }
    }
}

/**
 * 2. Access Status & 2-Day Trial Banner
 */
@Composable
private fun AccessStatusBanner(
    accessStatus: AccessStatus,
    hardwareId: String,
    isAdsRemoved: Boolean = false,
    removeAdsExpiryMs: Long = 0L
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (isAdsRemoved) {
            val adFreeRemaining = (removeAdsExpiryMs - LicenseManager.getCurrentServerTimeMs()).coerceAtLeast(0L)
            val adFreeLabel = if (adFreeRemaining > 0L) LicenseManager.formatRemainingTime(adFreeRemaining) else "Active"
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("status_remove_ads_active_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = Color(0xFF8B5CF6).copy(alpha = 0.12f)
                ),
                border = BorderStroke(1.2.dp, Color(0xFF8B5CF6).copy(alpha = 0.55f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF8B5CF6),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Remove Ads Pass Active • $adFreeLabel",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Banner ads disabled only. Pro features still require Daily/Weekly/Monthly Pass, Trial, or Points filters.",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        when (accessStatus) {
        is AccessStatus.PassActive -> {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("status_pass_active_card"),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = PrimaryEmerald.copy(alpha = 0.12f)
                ),
                border = BorderStroke(1.5.dp, PrimaryEmerald.copy(alpha = 0.6f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = PrimaryEmerald,
                        modifier = Modifier.size(46.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Active Pass: ${accessStatus.passTier.title}",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = PrimaryEmerald
                            ) {
                                Text(
                                    text = "ACTIVE",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    ),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Remaining: ${accessStatus.formattedRemaining}",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = PrimaryEmerald
                            )
                        )
                        Text(
                            text = "Auto-accept is active with zero points deduction per ride.",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        is AccessStatus.TrialActive -> {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("status_trial_active_card"),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = Color(0xFF0284C7).copy(alpha = 0.12f)
                ),
                border = BorderStroke(1.5.dp, Color(0xFF0284C7).copy(alpha = 0.6f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF0284C7),
                        modifier = Modifier.size(46.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.ElectricBolt,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "2-Day Free Trial Active",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xFF0284C7)
                            ) {
                                Text(
                                    text = "FREE TRIAL",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    ),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Remaining: ${accessStatus.formattedRemaining}",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0284C7)
                            )
                        )
                        Text(
                            text = "Hardware locked: $hardwareId (Full access unlocked)",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        is AccessStatus.Expired -> {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("status_expired_card"),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                ),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Free Mode • Pro Pass Inactive",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.error
                                )
                            )
                            Text(
                                text = "Buy any 1 or multiple filters with Points in Filter Rules, or activate a Daily / Weekly / Monthly Pass below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Text(
                        text = accessStatus.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        is AccessStatus.Loading -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    Text("Verifying cloud license & pass status...", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    }
}

/**
 * 3. Individual Subscription Pass Card with SMART DYNAMIC ACTION BUTTONS
 */
@Composable
private fun PassCard(
    passTier: PassTier,
    pointsBalance: Int,
    isProcessing: Boolean,
    isPaymentSystemActive: Boolean = true,
    onBuyWithPoints: () -> Unit,
    onPayViaUpi: () -> Unit
) {
    val effectivePoints = passTier.effectivePointsCost()
    val effectivePrice = passTier.effectivePriceInInr()
    val hasEnoughPoints = pointsBalance >= effectivePoints
    val isWeekly = passTier == PassTier.WEEKLY
    val isMonthly = passTier == PassTier.MONTHLY
    val isRemoveAds = passTier == PassTier.REMOVE_ADS

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pass_card_${passTier.id}"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = DarkSurface
        ),
        border = if (isWeekly) {
            BorderStroke(1.75.dp, AmberAccent.copy(alpha = 0.75f))
        } else if (isMonthly) {
            BorderStroke(1.75.dp, PrimaryEmerald.copy(alpha = 0.8f))
        } else if (isRemoveAds) {
            BorderStroke(1.5.dp, Color(0xFF8B5CF6).copy(alpha = 0.75f))
        } else {
            BorderStroke(1.dp, SurfaceStroke)
        },
        elevation = CardDefaults.cardElevation(defaultElevation = if (isWeekly || isMonthly || isRemoveAds) 3.dp else 1.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (isWeekly || isMonthly || isRemoveAds) {
                val stripColor = when {
                    isMonthly -> PrimaryEmerald
                    isWeekly -> AmberAccent
                    else -> Color(0xFF8B5CF6)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(stripColor.copy(alpha = 0.16f))
                        .padding(horizontal = 18.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = when {
                            isMonthly -> "BEST VALUE • MAXIMUM SAVINGS"
                            isWeekly -> "MOST POPULAR CAPTAIN CHOICE"
                            else -> "AD-FREE APP EXPERIENCE"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp,
                            fontSize = 10.sp
                        ),
                        color = if (isWeekly) AmberBright else stripColor
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
            // Header Row: Title, Tag, and Price
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = passTier.title,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = when {
                            isWeekly -> AmberAccent.copy(alpha = 0.2f)
                            isMonthly -> PrimaryEmerald.copy(alpha = 0.2f)
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                    ) {
                        Text(
                            text = passTier.tag,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    isWeekly -> AmberBright
                                    isMonthly -> PrimaryEmerald
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            ),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                // Dual Price Display: INR & Points
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "₹$effectivePrice",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                    Text(
                        text = "$effectivePoints Points",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = AmberAccent
                        )
                    )
                }
            }

            Text(
                text = passTier.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Features Checklist
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (isRemoveAds) {
                    PassFeatureItem("Removes all banner ads across the app (${passTier.durationDays} Days)")
                    PassFeatureItem("Ads-only pass: does not unlock filters or Pro auto-accept")
                    PassFeatureItem("Pair with Daily/Weekly/Monthly Pass, Trial, or Points filters")
                } else {
                    PassFeatureItem("Unlocks all unlocked filters & high-speed auto-acceptance (${passTier.durationDays} Day${if (passTier.durationDays > 1) "s" else ""})")
                    PassFeatureItem("Zero point deduction per accepted ride")
                    PassFeatureItem("Surge radar & manual filter threshold customization")
                    PassFeatureItem("Note: Banner ads require a separate Remove Ads Pass")
                    if (isWeekly || isMonthly) {
                        PassFeatureItem("High-priority voice text-to-speech announcer")
                    }
                    if (isMonthly) {
                        PassFeatureItem("Cross-device sync & hardware transfer support")
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // SMART DYNAMIC BUTTONS UI
            if (!isPaymentSystemActive) {
                // Payment system is offline for scheduled maintenance: hide purchase buttons
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("payment_offline_badge_${passTier.id}"),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Purchases Offline for Maintenance",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
            } else if (hasEnoughPoints) {
                // CASE 1: User has sufficient Points balance
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Primary Action: Buy with Points
                    Button(
                        onClick = onBuyWithPoints,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("buy_points_${passTier.id}"),
                        shape = RoundedCornerShape(12.dp),
                        enabled = !isProcessing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isMonthly) PrimaryEmerald else MaterialTheme.colorScheme.primary,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.LockOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "$effectivePoints Points Se Kholein",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    }

                    // Secondary Action: Or Pay ₹X via UPI
                    OutlinedButton(
                        onClick = onPayViaUpi,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("pay_upi_alt_${passTier.id}"),
                        shape = RoundedCornerShape(12.dp),
                        enabled = !isProcessing,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Payment,
                            contentDescription = null,
                            tint = PrimaryEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Ya ₹$effectivePrice UPI Se Pay Karein",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                    }
                }
            } else {
                // CASE 2: User has insufficient Points balance
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Primary Action: Pay via UPI
                    Button(
                        onClick = onPayViaUpi,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("pay_upi_${passTier.id}"),
                        shape = RoundedCornerShape(12.dp),
                        enabled = !isProcessing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PrimaryEmerald,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.FlashOn,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "₹$effectivePrice UPI Se Pay Karein",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    }

                    // Status Information: Points Required
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("points_status_${passTier.id}"),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccountBalanceWallet,
                                contentDescription = null,
                                tint = AmberAccent,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "$effectivePoints Points Chahiye (Aapke paas $pointsBalance pts)",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun PassFeatureItem(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Check,
            contentDescription = null,
            tint = PrimaryEmerald,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * 4. UPI Payment Dialog with native UPI intent trigger & Sandbox instant test option
 */
@Composable
private fun UpiPaymentDialog(
    passTier: PassTier,
    isProcessing: Boolean,
    onDismiss: () -> Unit,
    onNavigateToPaymentVerification: () -> Unit,
    onLaunchUpi: () -> Unit,
    onSimulateSuccess: () -> Unit
) {
    val paymentConfig by com.example.data.repository.AppConfigRepository.currentPaymentConfig.collectAsState()
    val effectivePrice = remember(paymentConfig, passTier) { passTier.effectivePriceInInr() }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.FlashOn,
                contentDescription = null,
                tint = PrimaryEmerald,
                modifier = Modifier.size(36.dp)
            )
        },
        title = {
            Text(
                text = "Pay ₹$effectivePrice via UPI",
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Activate ${passTier.title} (${passTier.durationDays} Days) directly through your preferred UPI app.",
                    style = MaterialTheme.typography.bodyMedium
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Pass Plan:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(passTier.title, fontWeight = FontWeight.Bold)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Amount to Pay:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("₹$effectivePrice INR", fontWeight = FontWeight.ExtraBold, color = PrimaryEmerald)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Validity:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${passTier.durationDays} Day(s)", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Text(
                    text = "Supported: Google Pay, PhonePe, Paytm, BHIM, and any Indian bank UPI app.",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onLaunchUpi,
                enabled = !isProcessing,
                colors = ButtonDefaults.buttonColors(containerColor = PrimaryEmerald)
            ) {
                if (isProcessing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text("Open UPI App", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onNavigateToPaymentVerification,
                    enabled = !isProcessing
                ) {
                    Text("Enter UTR", color = PrimaryEmerald, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onDismiss, enabled = !isProcessing) {
                    Text("Cancel")
                }
            }
        }
    )
}

/**
 * Helper extension to resolve Activity from Compose Context hierarchy.
 */
private fun android.content.Context.findActivity(): Activity? {
    var currentContext = this
    while (currentContext is android.content.ContextWrapper) {
        if (currentContext is Activity) return currentContext
        currentContext = currentContext.baseContext
    }
    return null
}

/**
 * EarnFreePointsCard - Prominently displays the AdMob Rewarded Video Ad option.
 * Captains can watch a short ad to earn 5 free Points credited directly via Zero-Trust Action Queue.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EarnFreePointsCard(
    isLoggedIn: Boolean,
    onTriggerGoogleSignIn: () -> Unit,
    onRewardEarned: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isAdLoading by RewardedAdManager.isLoadingState.collectAsState()
    val isAdNoFill by RewardedAdManager.isNoFillState.collectAsState()
    val isAdFailed by RewardedAdManager.isAdFailedState.collectAsState()
    val adErrorMessage by RewardedAdManager.lastErrorMessage.collectAsState()
    val hasFailure = (isAdNoFill || isAdFailed) && !isAdLoading && !RewardedAdManager.isAdLoaded()

    val handleEarnPointsClick: () -> Unit = {
        if (!isLoggedIn) {
            Toast.makeText(
                context,
                "Please sign in with Google first to store earned points in your wallet.",
                Toast.LENGTH_SHORT
            ).show()
            onTriggerGoogleSignIn()
        } else {
            val activity = context.findActivity()
            if (activity == null) {
                Toast.makeText(context, "Activity unavailable to show video ad.", Toast.LENGTH_SHORT).show()
            } else if (RewardedAdManager.isAdLoaded()) {
                RewardedAdManager.showAd(activity) {
                    onRewardEarned()
                }
            } else {
                Toast.makeText(
                    context,
                    RewardedAdManager.getUnavailableMessage(),
                    Toast.LENGTH_SHORT
                ).show()
                RewardedAdManager.forceRetryLoadAd(context)
            }
        }
    }

    ElevatedCard(
        modifier = modifier
            .fillMaxWidth()
            .clickable { handleEarnPointsClick() }
            .testTag("earn_free_points_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = AmberAccent.copy(alpha = 0.18f),
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.CardGiftcard,
                        contentDescription = "Earn Free Points",
                        tint = AmberAccent,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Free Points Kamayein",
                        modifier = Modifier.align(Alignment.CenterVertically),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = AmberAccent.copy(alpha = 0.2f),
                        modifier = Modifier.align(Alignment.CenterVertically)
                    ) {
                        Text(
                            text = "+5 Pts",
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = AmberAccent
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (hasFailure) {
                        adErrorMessage ?: RewardedAdManager.NO_FILL_USER_MESSAGE
                    } else {
                        "Chhota video ad dekh kar turant +5 Points paayein"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hasFailure) AmberBright else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = handleEarnPointsClick,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberAccent,
                    contentColor = Color.Black
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("earn_points_ad_button")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = when {
                            isAdLoading && !RewardedAdManager.isAdLoaded() -> "Load Ho Raha..."
                            hasFailure -> "Retry"
                            else -> "Ad Dekhein"
                        },
                        maxLines = 1,
                        softWrap = false,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        }
    }
}

/**
 * Prominent Notice Card displayed when the payment & licensing system is offline for maintenance.
 */
@Composable
fun PaymentSystemOfflineNoticeCard(
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("payment_system_offline_notice"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Maintenance Warning",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Payment System Offline",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "The payment system is currently offline for scheduled maintenance. Please check back later.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f)
                )
            }
        }
    }
}



