package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Paid
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stars
import com.example.data.repository.AppConfigRepository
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.LicenseManager
import com.example.ReferralManager
import com.example.auth.GoogleAuthManager
import com.example.ui.components.GoogleSignInBottomSheet
import kotlinx.coroutines.launch

private val WhatsAppColor = Color(0xFF25D366)
private val GoldAccent = Color(0xFFF59E0B)
private val EmeraldSuccess = Color(0xFF10B981)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReferAndEarnScreen(
    onNavigateBack: () -> Unit = {},
    showTopBar: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()

    BackHandler {
        onNavigateBack()
    }

    // Reactive StateFlows from LicenseManager & GoogleAuthManager
    val userAuthState by GoogleAuthManager.userAuthState.collectAsState()
    val pointsBalance by LicenseManager.pointsBalance.collectAsState()
    val referralCode by LicenseManager.referralCode.collectAsState()
    val hasClaimedReferral by LicenseManager.hasClaimedReferral.collectAsState()
    val referralCount by LicenseManager.referralCount.collectAsState()
    val pendingInvite by ReferralManager.pendingInviteCode.collectAsState()
    val appConfig by AppConfigRepository.currentAppConfig.collectAsState()

    var inputCode by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var successMessage by remember { mutableStateOf<String?>(null) }
    var copiedRecently by remember { mutableStateOf(false) }
    var showSignInSheet by remember { mutableStateOf(false) }

    // Auto-fill invite code if arrived from deep link
    LaunchedEffect(pendingInvite) {
        if (pendingInvite.isNotBlank() && inputCode.isBlank() && !hasClaimedReferral) {
            inputCode = pendingInvite.filter { it.isLetterOrDigit() }.take(8).uppercase()
        }
    }

    if (showSignInSheet) {
        GoogleSignInBottomSheet(
            isMandatory = !userAuthState.isLoggedIn,
            onDismissRequest = { showSignInSheet = false },
            onSignInSuccess = {
                showSignInSheet = false
                Toast.makeText(context, "Signed in successfully!", Toast.LENGTH_SHORT).show()
            }
        )
    }

    val screenContent: @Composable (PaddingValues) -> Unit = { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Header Card: Welcome Bonus: 50 Pts & Referral Bonus: +20 Pts
            item {
                BonusHeaderCard(
                    pointsBalance = pointsBalance.toLong(),
                    hasClaimedWelcomeBonus = hasClaimedReferral
                )
            }

            // 2. User's Own Referral Code Card with Read-Only Field & Copy Button & Referral Count
            item {
                val displayCode = referralCode ?: if (userAuthState.isLoggedIn) "GENERATING..." else "SIGN IN"
                MyReferralCodeCard(
                    referralCode = displayCode,
                    referralCount = referralCount.toLong(),
                    isLoggedIn = userAuthState.isLoggedIn,
                    copiedRecently = copiedRecently,
                    onCopyCode = {
                        val code = referralCode
                        if (!code.isNullOrBlank()) {
                            copyReferralCode(context, code)
                            copiedRecently = true
                        } else if (!userAuthState.isLoggedIn) {
                            showSignInSheet = true
                        }
                    },
                    onShareGeneral = {
                        val code = referralCode
                        if (!code.isNullOrBlank()) {
                            shareGeneral(context, code, appConfig.dynamicAppDownloadUrl)
                        } else if (!userAuthState.isLoggedIn) {
                            showSignInSheet = true
                        }
                    },
                    onShareWhatsApp = {
                        val code = referralCode
                        if (!code.isNullOrBlank()) {
                            shareOnWhatsApp(context, code, appConfig.dynamicAppDownloadUrl)
                        } else if (!userAuthState.isLoggedIn) {
                            showSignInSheet = true
                        }
                    },
                    onSignInRequest = { showSignInSheet = true }
                )
            }

            // 3. Claim Referral Code Card (Disables input & button when hasClaimedReferral is true)
            item {
                EnterReferralCodeCard(
                    isLoggedIn = userAuthState.isLoggedIn,
                    hasClaimedReferral = hasClaimedReferral,
                    inputCode = inputCode,
                    onCodeChange = {
                        inputCode = it.filter { ch -> ch.isLetterOrDigit() }.take(8).uppercase()
                        if (errorMessage != null) errorMessage = null
                        if (successMessage != null) successMessage = null
                    },
                    isSubmitting = isSubmitting,
                    errorMessage = errorMessage,
                    successMessage = successMessage,
                    onSignInRequest = { showSignInSheet = true },
                    onSubmitCode = {
                        if (isSubmitting) return@EnterReferralCodeCard
                        focusManager.clearFocus()
                        errorMessage = null
                        successMessage = null

                        if (!userAuthState.isLoggedIn) {
                            showSignInSheet = true
                            return@EnterReferralCodeCard
                        }

                        val trimmed = inputCode.trim()
                        if (trimmed.isBlank()) {
                            errorMessage = "Please enter a referral code."
                            return@EnterReferralCodeCard
                        }

                        if (trimmed.length != 8) {
                            errorMessage = "Referral code must be exactly 8 characters."
                            return@EnterReferralCodeCard
                        }

                        if (referralCode != null && trimmed.equals(referralCode, ignoreCase = true)) {
                            errorMessage = "Cannot use your own code"
                            return@EnterReferralCodeCard
                        }

                        if (hasClaimedReferral) {
                            errorMessage = "Bonus Already Claimed"
                            return@EnterReferralCodeCard
                        }

                        isSubmitting = true
                        coroutineScope.launch {
                            val result = ReferralManager.claimReferralCode(context, trimmed)
                            isSubmitting = false
                            result.onSuccess {
                                successMessage = "Referral applied! +50 Points added to your account."
                                inputCode = ""
                                ReferralManager.clearPendingInviteCode(context)
                                Toast.makeText(context, "Claimed! +50 Points Added", Toast.LENGTH_LONG).show()
                            }.onFailure { err ->
                                val msg = err.message ?: "Failed to claim referral code."
                                errorMessage = msg
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                )
            }

            // 4. Referral Program Guide
            item {
                ReferralInstructionsCard()
            }

            item {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showTopBar) {
        Scaffold(
            modifier = modifier
                .fillMaxSize()
                .testTag("refer_and_earn_screen"),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "Doston Ko Bhejein (Refer & Earn)",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("refer_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Navigate Back"
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface
                    )
                )
            }
        ) { paddingValues ->
            screenContent(paddingValues)
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxSize()
                .testTag("refer_and_earn_screen")
        ) {
            screenContent(PaddingValues(0.dp))
        }
    }
}

/**
 * 1. Bonus Header Card:
 * Displays "Welcome Bonus: 50 Pts" and "Referral Bonus: +20 Pts"
 */
@Composable
private fun BonusHeaderCard(
    pointsBalance: Long,
    hasClaimedWelcomeBonus: Boolean,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("referral_bonus_header_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, GoldAccent.copy(alpha = 0.4f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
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
                        color = GoldAccent.copy(alpha = 0.2f),
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Paid,
                                contentDescription = null,
                                tint = GoldAccent,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "Mera Points Balance",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "$pointsBalance PTS",
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = "1 PT = ₹1",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Welcome Bonus 50 Pts
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Welcome Bonus",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "50 Pts",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = if (hasClaimedWelcomeBonus) EmeraldSuccess else MaterialTheme.colorScheme.primary
                            )
                        )
                        Text(
                            text = if (hasClaimedWelcomeBonus) "Mil Chuka" else "Uplabdh Hai",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                color = if (hasClaimedWelcomeBonus) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                // Referral Bonus +20 Pts
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Referral Bonus",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "+20 Pts",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = GoldAccent
                            )
                        )
                        Text(
                            text = "Har Dost Par",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
            }
        }
    }
}

/**
 * 2. User's Own Referral Code Card:
 * Displays user's referral code in read-only field with Copy button & referral count
 */
@Composable
private fun MyReferralCodeCard(
    referralCode: String,
    referralCount: Long,
    isLoggedIn: Boolean,
    copiedRecently: Boolean,
    onCopyCode: () -> Unit,
    onShareGeneral: () -> Unit,
    onShareWhatsApp: () -> Unit,
    onSignInRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("my_referral_code_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Apna Code Share Karein",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Har dost ke join karne par +20 Points paayein",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Referral Count Badge
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Group,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "$referralCount Dost",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }
            }

            if (!isLoggedIn) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Apna referral code banane aur free points kamane ke liye Google Sign In karein.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onSignInRequest,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Google Se Sign In Karein")
                        }
                    }
                }
            } else {
                // Read-Only Referral Code Field with Copy Button
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = CardDefaults.outlinedCardBorder(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = "MERA CODE",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.sp,
                                    letterSpacing = 1.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = referralCode,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace,
                                    letterSpacing = 3.sp
                                ),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        FilledTonalButton(
                            onClick = onCopyCode,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("copy_referral_code_button")
                        ) {
                            Icon(
                                imageVector = if (copiedRecently) Icons.Default.CheckCircle else Icons.Default.ContentCopy,
                                contentDescription = "Copy Code",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (copiedRecently) "Copy Ho Gaya!" else "Copy")
                        }
                    }
                }

                // Share Buttons Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onShareGeneral,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("share_code_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share Code",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Code Share Karein",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }

                    OutlinedButton(
                        onClick = onShareWhatsApp,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("share_whatsapp_button"),
                        border = BorderStroke(1.dp, WhatsAppColor)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Send,
                            contentDescription = "WhatsApp",
                            tint = WhatsAppColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 3. Claim Referral Code Card:
 * OutlinedTextField + Submit Button. Disables both when hasClaimedReferral is true.
 */
@Composable
private fun EnterReferralCodeCard(
    isLoggedIn: Boolean,
    hasClaimedReferral: Boolean,
    inputCode: String,
    onCodeChange: (String) -> Unit,
    isSubmitting: Boolean,
    errorMessage: String?,
    successMessage: String?,
    onSignInRequest: () -> Unit,
    onSubmitCode: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("enter_referral_code_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Dost Ka Code Daalein",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (hasClaimedReferral) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = EmeraldSuccess.copy(alpha = 0.15f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = EmeraldSuccess,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "MIL CHUKA",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    color = EmeraldSuccess
                                )
                            )
                        }
                    }
                }
            }

            if (!isLoggedIn) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Dost ka referral code daal kar 50 free points paane ke liye Google Sign In karein.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onSignInRequest,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Google Se Sign In Karein")
                        }
                    }
                }
            } else {
                Text(
                    text = if (hasClaimedReferral)
                        "Aap is account par apna 50-point welcome bonus pehle hi le chuke hain."
                    else
                        "8-digit referral code daalein aur 50 free points paayein.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // OutlinedTextField for entering 8-digit referral code
                OutlinedTextField(
                    value = if (hasClaimedReferral) "BONUS CLAIMED" else inputCode,
                    onValueChange = onCodeChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("referral_code_input"),
                    placeholder = {
                        Text(
                            text = "e.g. OM123456",
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 2.sp
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (hasClaimedReferral) Icons.Default.Lock else Icons.Default.CardGiftcard,
                            contentDescription = null,
                            tint = if (hasClaimedReferral) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary
                        )
                    },
                    singleLine = true,
                    enabled = !hasClaimedReferral && !isSubmitting,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (!hasClaimedReferral) onSubmitCode() }
                    ),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        disabledBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        disabledTextColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    )
                )

                // Error Message Notice
                AnimatedVisibility(
                    visible = errorMessage != null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    errorMessage?.let { err ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                ),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                // Success Message Notice
                AnimatedVisibility(
                    visible = successMessage != null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    successMessage?.let { msg ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = EmeraldSuccess.copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = EmeraldSuccess
                                ),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                // Submit Button with Loading Indicator and "Bonus Already Claimed" when claimed
                Button(
                    onClick = onSubmitCode,
                    enabled = !hasClaimedReferral && !isSubmitting && inputCode.trim().length == 8,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("submit_referral_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Check Ho Raha Hai...")
                    } else if (hasClaimedReferral) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = EmeraldSuccess,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Bonus Mil Chuka Hai",
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Submit Karein",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

/**
 * 4. Explainer Guide
 */
@Composable
private fun ReferralInstructionsCard(
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Refer & Earn Kaise Kaam Karta Hai",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(26.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "1",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                Column {
                    Text(
                        text = "Apna Code Share Karein",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Apna 8-digit referral code baaki drivers ko WhatsApp ya share button se bhejein.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(26.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "2",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                Column {
                    Text(
                        text = "Dono Ko Points Milenge",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Aapke dost ko 50 Welcome Points milenge, aur aapko +20 Referral Points.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * Copies referral code to the system clipboard.
 */
private fun copyReferralCode(context: Context, code: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val clip = ClipData.newPlainText("Order Master Referral Code", code)
    clipboard?.setPrimaryClip(clip)
    Toast.makeText(context, "Referral Code '$code' copied to clipboard!", Toast.LENGTH_SHORT).show()
}

/**
 * Shares referral link via Android system share sheet using dynamic download link.
 */
private fun shareGeneral(context: Context, code: String, downloadUrl: String? = null) {
    val dynamicUrl = downloadUrl?.trim().takeIf { !it.isNullOrBlank() }
    val inviteUrl = if (dynamicUrl != null) {
        if (dynamicUrl.contains("?")) "$dynamicUrl&code=$code" else "$dynamicUrl?code=$code"
    } else {
        "https://ordermaster.app/invite?code=$code"
    }
    val message = "Get 50 free points in Order Master! Use my invite code: $code\nDownload the app: $inviteUrl"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "Order Master Invite")
        putExtra(Intent.EXTRA_TEXT, message)
    }
    try {
        val chooser = Intent.createChooser(intent, "Share Invite Link via").apply {
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    } catch (_: Exception) {
        copyReferralCode(context, code)
        Toast.makeText(context, "No share app available — referral code copied!", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Shares referral link via WhatsApp using dynamic download link.
 */
private fun shareOnWhatsApp(context: Context, code: String, downloadUrl: String? = null) {
    val dynamicUrl = downloadUrl?.trim().takeIf { !it.isNullOrBlank() }
    val inviteUrl = if (dynamicUrl != null) {
        if (dynamicUrl.contains("?")) "$dynamicUrl&code=$code" else "$dynamicUrl?code=$code"
    } else {
        "https://ordermaster.app/invite?code=$code"
    }
    val message = "Get 50 free points in Order Master! Use my invite code: $code\nDownload the app: $inviteUrl"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        `package` = "com.whatsapp"
        putExtra(Intent.EXTRA_TEXT, message)
        if (context !is android.app.Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        shareGeneral(context, code, downloadUrl)
    }
}
