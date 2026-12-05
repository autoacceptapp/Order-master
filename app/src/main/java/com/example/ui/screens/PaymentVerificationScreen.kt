package com.example.ui.screens

import android.app.Activity
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.asImageBitmap
import com.example.QrCodeGenerator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.GlobalAdminManager
import com.example.LicenseManager
import com.example.PassManager
import com.example.PassTier
import com.example.data.PaymentVerificationState
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberBright
import com.example.ui.theme.PrimaryEmerald

/**
 * PaymentVerificationScreen
 *
 * Automated UPI Payment Verification Screen via Firebase Firestore.
 * Handles:
 * - Scenario A: Server updated pending_verifications/{utr} first (Instant Match).
 * - Scenario B: User entered UTR first (Real-time snapshot listener on pending_verifications/{utr}).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentVerificationScreen(
    onNavigateBack: () -> Unit,
    onVerificationSuccess: () -> Unit = onNavigateBack,
    onNavigateToHelpSupport: () -> Unit = {},
    initialTier: PassTier? = null,
    viewModel: PaymentVerificationViewModel = viewModel(),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current

    val uiState by viewModel.uiState.collectAsState()
    val utrInput by viewModel.utrInput.collectAsState()
    val utrInputNotice by viewModel.utrInputNotice.collectAsState()
    val selectedTier by viewModel.selectedTier.collectAsState()
    val isUtrValid by viewModel.isUtrValid.collectAsState()
    val isPaymentSystemActive by GlobalAdminManager.isPaymentSystemActive.collectAsState()
    val paymentConfig by com.example.data.repository.AppConfigRepository.currentPaymentConfig.collectAsState()

    var merchantVpa by remember { mutableStateOf("") }
    var merchantName by remember { mutableStateOf("OrderMaster Captain Store") }

    LaunchedEffect(initialTier) {
        if (initialTier != null) {
            viewModel.onSelectTier(initialTier)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.onScreenResumed(context)
        val (upi, name) = com.example.data.PaymentVerificationRepository.fetchPaymentConfig(context)
        merchantVpa = upi
        if (name.isNotBlank()) {
            merchantName = name
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onScreenResumed(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.detachRealtimeListenerOnly()
        }
    }

    BackHandler {
        viewModel.detachRealtimeListenerOnly()
        onNavigateBack()
    }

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
                        onClick = {
                            viewModel.detachRealtimeListenerOnly()
                            onNavigateBack()
                        },
                        modifier = Modifier.testTag("verify_back_button")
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
                            text = "UPI Payment Check",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Bank SMS Se Turant Pass Chalu",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onNavigateToHelpSupport,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("payment_help_support_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                            contentDescription = "Help & Support",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = PrimaryEmerald.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, PrimaryEmerald.copy(alpha = 0.3f)),
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                tint = PrimaryEmerald,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Automated Sync",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = PrimaryEmerald,
                                    fontSize = 11.sp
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
                .padding(innerPadding)
                .imePadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {

            // 1. Success Banner / Card (if already verified successfully)
            if (uiState is PaymentVerificationState.Success) {
                val success = uiState as PaymentVerificationState.Success
                item {
                    VerificationSuccessCard(
                        successState = success,
                        onContinue = onVerificationSuccess
                    )
                }
            }

            // 2. Real-time Pending Banner (Scenario B)
            if (uiState is PaymentVerificationState.Pending) {
                val pending = uiState as PaymentVerificationState.Pending
                item {
                    PendingVerificationBanner(
                        pendingState = pending,
                        onRecheck = { viewModel.recheckPendingStatus(context) },
                        onCancel = { viewModel.cancelPending(context) },
                        onTimeoutReached = { viewModel.onPendingTimeoutReached(context) }
                    )
                }
            }

            // 2b. Delayed-SMS Self-Healing Background Review Card
            if (uiState is PaymentVerificationState.PendingBackgroundReview) {
                val bgState = uiState as PaymentVerificationState.PendingBackgroundReview
                item {
                    PendingBackgroundReviewCard(
                        state = bgState,
                        onCheckStatus = { viewModel.recheckPendingStatus(context) },
                        onChangeUtr = { viewModel.cancelPending(context) }
                    )
                }
            }

            // 3. Error Banner (if error occurred)
            if (uiState is PaymentVerificationState.Error) {
                val err = uiState as PaymentVerificationState.Error
                item {
                    VerificationErrorCard(
                        errorState = err,
                        onRetry = { viewModel.submitVerification(context) },
                        onDismiss = { viewModel.resetState() }
                    )
                }
            }

            // Prominent Payment System Offline Maintenance Notice Card
            if (!isPaymentSystemActive) {
                item {
                    PaymentSystemOfflineNoticeCard()
                }
            }

            // 4. Pass Tier Selector Chip Row (Hidden during active Pending / Background Review so user cannot double-pay)
            val isPendingTracking = uiState is PaymentVerificationState.Pending ||
                uiState is PaymentVerificationState.PendingBackgroundReview
            if (isPaymentSystemActive && uiState !is PaymentVerificationState.Success && !isPendingTracking) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "1. APNA PLAN CHUNEIN",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PassTier.entries.forEach { tier ->
                                val isSelected = selectedTier == tier
                                val chipPrice = remember(paymentConfig, tier) { tier.effectivePriceInInr() }
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { viewModel.onSelectTier(tier) },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    label = {
                                        Text(
                                            text = "${tier.title} (₹$chipPrice)",
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    leadingIcon = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = PrimaryEmerald.copy(alpha = 0.15f),
                                        selectedLabelColor = PrimaryEmerald,
                                        selectedLeadingIconColor = PrimaryEmerald
                                    )
                                )
                            }
                        }
                    }
                }

                // 5. QR-First Merchant Payment & 1-Tap Copy Card
                item {
                    val effectiveAmount = remember(paymentConfig, selectedTier) { selectedTier.effectivePriceInInr() }
                    MerchantPaymentQrCard(
                        selectedTier = selectedTier,
                        effectiveAmountInr = effectiveAmount,
                        merchantVpa = merchantVpa,
                        merchantName = merchantName,
                        onCopyVpa = {
                            clipboardManager.setText(AnnotatedString(merchantVpa))
                            Toast.makeText(context, "UPI ID copied: $merchantVpa", Toast.LENGTH_SHORT).show()
                        },
                        onCopyAmount = {
                            clipboardManager.setText(AnnotatedString(effectiveAmount.toString()))
                            Toast.makeText(context, "Exact amount copied: ₹$effectiveAmount", Toast.LENGTH_SHORT).show()
                        },
                        onOpenUpi = {
                            val act = context as? Activity
                            if (act != null) {
                                PassManager.initiateUpiPayment(
                                    activity = act,
                                    passTier = selectedTier,
                                    payeeVpa = merchantVpa,
                                    payeeName = merchantName,
                                    onSuccess = { txnId ->
                                        if (txnId.length == 12 && txnId.all { it.isDigit() }) {
                                            viewModel.onUtrChanged(txnId)
                                            viewModel.submitVerification(context)
                                        }
                                    },
                                    onFailed = { /* ignore cancellation */ }
                                )
                            }
                        }
                    )
                }

                // 6. 12-Digit UTR Input Card
                item {
                    UtrInputCard(
                        utrInput = utrInput,
                        isUtrValid = isUtrValid,
                        utrInputNotice = utrInputNotice,
                        uiState = uiState,
                        onUtrChanged = { viewModel.onUtrChanged(it) },
                        onPaste = {
                            val sysClipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clipText = sysClipboard?.primaryClip?.getItemAt(0)?.text?.toString() ?: ""
                            if (clipText.isNotBlank()) {
                                val extraction = viewModel.onPasteFromClipboard(clipText)
                                val toastMsg = when {
                                    extraction.noUtrFoundInPastedText ->
                                        "SMS me 12-digit UTR nahi mila — sirf 12-digit Ref number copy karein"
                                    extraction.extractedFromSms ->
                                        "SMS se 12-digit UTR auto-extract ho gaya!"
                                    extraction.digits.isNotEmpty() ->
                                        "UTR pasted from clipboard"
                                    else ->
                                        "Clipboard me valid UTR digits nahi mile"
                                }
                                Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onClear = { viewModel.onUtrChanged("") },
                        onSubmit = {
                            focusManager.clearFocus()
                            viewModel.submitVerification(context)
                        }
                    )
                }

                // 7. How Verification Works (Informational Guide)
                item {
                    VerificationExplainerCard()
                }
            } else if (isPaymentSystemActive && isPendingTracking) {
                item {
                    VerificationExplainerCard()
                }
            }

            // 8. Help & Support Card
            item {
                PaymentHelpSupportCard(onOpenHelpSupport = onNavigateToHelpSupport)
            }
        }
    }
}

@Composable
private fun PaymentHelpSupportCard(
    onOpenHelpSupport: () -> Unit
) {
    OutlinedCard(
        onClick = onOpenHelpSupport,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("payment_help_support_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, PrimaryEmerald.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = PrimaryEmerald.copy(alpha = 0.14f),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.SupportAgent,
                            contentDescription = "Help & Support",
                            tint = PrimaryEmerald,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Payment / UTR Madad Chahiye?",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "Live UTR status check karein ya screenshot ke sath Support Ticket bhejein",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "Open Help & Support",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Scannable high-resolution UPI QR Code rendered dynamically from the UPI URI string.
 */
@Composable
fun ScannableUpiQrCode(
    upiUri: String,
    modifier: Modifier = Modifier,
    contentDescription: String = "Scan UPI QR Code to pay"
) {
    val qrBitmap = remember(upiUri) {
        QrCodeGenerator.generateQrCodeBitmap(
            content = upiUri,
            widthPx = 512,
            heightPx = 512
        )
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .background(Color.White, RoundedCornerShape(12.dp))
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        if (qrBitmap != null) {
            Image(
                bitmap = qrBitmap.asImageBitmap(),
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize()
            )
        } else if (upiUri.isBlank()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = PrimaryEmerald,
                    strokeWidth = 2.5.dp
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Loading merchant UPI QR...",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF475569),
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.QrCode,
                    contentDescription = null,
                    tint = Color(0xFF475569),
                    modifier = Modifier.size(36.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "UPI QR unavailable — pay using Merchant UPI ID below",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF475569),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

/**
 * Merchant Payment QR & UPI Details Card
 */
@Composable
private fun MerchantPaymentQrCard(
    selectedTier: PassTier,
    effectiveAmountInr: Int,
    merchantVpa: String,
    merchantName: String,
    onCopyVpa: () -> Unit,
    onCopyAmount: () -> Unit,
    onOpenUpi: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("merchant_payment_card"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Recommended QR-First Pill
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = PrimaryEmerald.copy(alpha = 0.14f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.QrCode,
                        contentDescription = null,
                        tint = PrimaryEmerald,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "2. QR SCAN YA UPI ID COPY KAREIN",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        ),
                        color = PrimaryEmerald
                    )
                }
            }

            // Header: Amount & Pass Name
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${selectedTier.title} Ke Liye Pay Karein",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "Validity: ${selectedTier.durationDays} Din • Bilkul sahi ₹$effectiveAmountInr bhejein",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = PrimaryEmerald.copy(alpha = 0.15f)
                ) {
                    Text(
                        text = "₹$effectiveAmountInr",
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            color = PrimaryEmerald
                        ),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            val txRef = remember(merchantVpa, selectedTier, effectiveAmountInr) {
                val rawUid = runCatching {
                    com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
                }.getOrNull()
                    ?.filter { it.isLetterOrDigit() }
                    ?.ifEmpty { "USER" }
                    ?: "USER"
                "OM_${rawUid.take(6)}_${System.currentTimeMillis() / 1000}"
            }

            val upiUri = remember(merchantVpa, selectedTier, effectiveAmountInr, txRef) {
                if (merchantVpa.isNotBlank()) {
                    QrCodeGenerator.getUpiUriString(
                        vpa = merchantVpa,
                        name = merchantName,
                        amount = effectiveAmountInr.toDouble(),
                        note = "Pass ${selectedTier.title}",
                        transactionRef = txRef
                    )
                } else {
                    ""
                }
            }

            // Primary QR Code Container
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.5.dp, PrimaryEmerald.copy(alpha = 0.45f)),
                modifier = Modifier.padding(vertical = 2.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(16.dp)
                ) {
                    ScannableUpiQrCode(
                        upiUri = upiUri,
                        modifier = Modifier.size(200.dp),
                        contentDescription = "Scan to pay ₹$effectiveAmountInr to $merchantVpa"
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Doosre phone se QR scan karein ya screenshot lekar GPay / PhonePe / Paytm me pay karein",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }

            // Merchant VPA Display
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "UPI ID (BILKUL SAHI ₹$effectiveAmountInr PAY KAREIN)",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = merchantVpa.ifBlank { "UPI ID load ho raha hai..." },
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                }
            }

            // Primary 1-Tap Actions: Copy UPI ID + Copy Exact Amount
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onCopyVpa,
                    enabled = merchantVpa.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryEmerald),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .heightIn(min = 48.dp)
                        .testTag("copy_upi_id_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "UPI ID Copy Karein",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                    )
                }

                FilledTonalButton(
                    onClick = onCopyAmount,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("copy_exact_amount_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "₹$effectiveAmountInr Copy",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }

            // Secondary Action: Direct Open UPI App (OutlinedButton to avoid NPCI personal-VPA intent failure confusion)
            OutlinedButton(
                onClick = onOpenUpi,
                enabled = merchantVpa.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("open_upi_app_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "UPI App Kholein (Optional)",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                )
            }

            Text(
                text = "Kuch UPI apps direct link block kar dete hain. QR scan karna ya UPI ID copy-paste karna 100% kaam karta hai.",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * 12-Digit UTR Input Card with instant validation, paste affordance, and action button.
 */
@Composable
private fun UtrInputCard(
    utrInput: String,
    isUtrValid: Boolean,
    utrInputNotice: PaymentVerificationViewModel.UtrInputNotice?,
    uiState: PaymentVerificationState,
    onUtrChanged: (String) -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    onSubmit: () -> Unit
) {
    val isLoading = uiState is PaymentVerificationState.Loading
    val isPending = uiState is PaymentVerificationState.Pending

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("utr_input_card"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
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
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "3. 12-DIGIT UTR NUMBER DAALEIN",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text(
                    text = "${utrInput.length} / 12 Digits",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = if (isUtrValid) PrimaryEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }

            // UTR Text Field
            OutlinedTextField(
                value = utrInput,
                onValueChange = onUtrChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("utr_text_field"),
                shape = RoundedCornerShape(14.dp),
                label = { Text("12-Digit UTR / Ref Number") },
                placeholder = { Text("e.g. 426719823451") },
                singleLine = true,
                enabled = !isLoading && !isPending,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = if (isUtrValid) ImeAction.Done else ImeAction.Default
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (isUtrValid) onSubmit()
                    }
                ),
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.QrCode,
                        contentDescription = null,
                        tint = if (isUtrValid) PrimaryEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (utrInput.isNotEmpty()) {
                            IconButton(
                                onClick = onClear,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = "Clear",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = onPaste,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentPaste,
                                contentDescription = "Paste",
                                tint = PrimaryEmerald
                            )
                        }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = if (isUtrValid) PrimaryEmerald else MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = if (isUtrValid) PrimaryEmerald.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outline
                ),
                supportingText = {
                    val (helperText, helperColor) = when {
                        utrInputNotice == PaymentVerificationViewModel.UtrInputNotice.NO_UTR_FOUND_IN_SMS ->
                            "⚠ Pasted SMS me 12-digit UTR nahi mila — sirf 12-digit UPI Ref / UTR number daalein" to AmberBright
                        utrInputNotice == PaymentVerificationViewModel.UtrInputNotice.EXTRACTED_FROM_SMS && isUtrValid ->
                            "✓ Bank SMS se 12-digit UTR auto-extract ho gaya! Ab Verify dabayein" to PrimaryEmerald
                        isUtrValid ->
                            "✓ 12-digit number sahi hai, ab Verify dabayein" to PrimaryEmerald
                        else ->
                            "GPay, PhonePe, Paytm receipt ya poora Bank SMS paste karein — 12-digit UTR apne-aap nikal jayega" to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(
                        text = helperText,
                        color = helperColor
                    )
                }
            )

            // Submit Button
            Button(
                onClick = onSubmit,
                enabled = isUtrValid && !isLoading && !isPending,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PrimaryEmerald,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("verify_utr_submit_button")
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Verify Ho Raha Hai...", fontWeight = FontWeight.Bold)
                } else {
                    Icon(
                        imageVector = Icons.Default.FlashOn,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isUtrValid) "Turant Verify Karein" else "12 Digits Daalein",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }
    }
}

/**
 * Scenario B Pending Banner:
 * Active while waiting for secure server automation to confirm the payment.
 * Displays a calm live 120s timer, phased Hinglish reassurance to eliminate timeout anxiety,
 * and a 1-tap manual server recheck button for poor 4G or delayed bank SMS.
 */
@Composable
private fun PendingVerificationBanner(
    pendingState: PaymentVerificationState.Pending,
    onRecheck: () -> Unit,
    onCancel: () -> Unit,
    onTimeoutReached: () -> Unit
) {
    var elapsedSeconds by remember(pendingState.utr, pendingState.submittedAtMs) {
        mutableLongStateOf(
            ((System.currentTimeMillis() - pendingState.submittedAtMs) / 1000L).coerceAtLeast(0L)
        )
    }
    var didNotifyTimeout by remember(pendingState.utr, pendingState.submittedAtMs) {
        mutableStateOf(false)
    }

    LaunchedEffect(pendingState.utr, pendingState.submittedAtMs) {
        while (true) {
            elapsedSeconds = ((System.currentTimeMillis() - pendingState.submittedAtMs) / 1000L).coerceAtLeast(0L)
            if (elapsedSeconds >= 120L && !didNotifyTimeout) {
                didNotifyTimeout = true
                onTimeoutReached()
                break
            }
            delay(1000L)
        }
    }

    val totalWindowSec = 120L
    val isExtendedWait = elapsedSeconds >= totalWindowSec
    val clampedProgress = (elapsedSeconds.coerceAtMost(totalWindowSec).toFloat() / totalWindowSec.toFloat())
    val formattedTimer = remember(elapsedSeconds, isExtendedWait) {
        if (isExtendedWait) {
            val mins = elapsedSeconds / 60L
            "${mins}m+ • UTR Safe Hai"
        } else {
            val mins = elapsedSeconds / 60L
            val secs = elapsedSeconds % 60L
            String.format(java.util.Locale.US, "%02d:%02d / 02:00", mins, secs)
        }
    }
    val reassuranceNote = remember(elapsedSeconds, pendingState.utr) {
        when {
            elapsedSeconds < 30L ->
                "Bank SMS ka intezaar hai... Aksar 10–30 second me pass auto-chalu ho jata hai."
            elapsedSeconds < 90L ->
                "Bank SMS thoda slow hai — ghabrayein nahi, aapka paisa aur UTR bilkul safe hai."
            elapsedSeconds < 120L ->
                "Server lagatar check kar raha hai — bas thoda aur intezaar karein ya Status Check dabayein."
            else ->
                "2 minute ho gaye (bank SMS delay normal hai). Aapka UTR ${pendingState.utr} server me safely saved hai — aap screen band bhi kar sakte hain, confirmation aate hi pass apne-aap chalu ho jayega."
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pending_verification_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = AmberAccent.copy(alpha = 0.12f)
        ),
        border = BorderStroke(1.5.dp, AmberAccent.copy(alpha = 0.8f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = AmberAccent,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isExtendedWait && !pendingState.isRechecking) {
                            Icon(
                                imageVector = Icons.Default.HourglassEmpty,
                                contentDescription = "UTR safely queued",
                                tint = Color.Black,
                                modifier = Modifier.size(22.dp)
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = Color.Black,
                                strokeWidth = 2.5.dp
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (isExtendedWait) "UTR Saved — Bank SMS Delayed" else "Waiting for Bank SMS",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isExtendedWait) PrimaryEmerald else AmberAccent
                        ) {
                            Text(
                                text = if (isExtendedWait) "SAFE" else "LIVE",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (isExtendedWait) Color.White else Color.Black
                                ),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "UTR: ${pendingState.utr}",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            ),
                            color = AmberBright
                        )
                        Text(
                            text = formattedTimer,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            ),
                            color = if (isExtendedWait) PrimaryEmerald else AmberBright,
                            modifier = Modifier.testTag("pending_timer_label")
                        )
                    }
                }
            }

            LinearProgressIndicator(
                progress = { clampedProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = if (isExtendedWait) PrimaryEmerald else AmberAccent,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = reassuranceNote,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 17.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (pendingState.message.isNotBlank()) {
                        Text(
                            text = "• ${pendingState.message}",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "• Aapka UTR /pending_verifications/${pendingState.utr} me safe hai — screen band karne par bhi pass auto-chalu hoga.",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = onRecheck,
                    enabled = !pendingState.isRechecking,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("recheck_pending_utr_button")
                ) {
                    if (pendingState.isRechecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Checking...",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Check Status Now",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Check Status Now",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                TextButton(
                    onClick = onCancel,
                    colors = ButtonDefaults.textButtonColors(contentColor = AmberBright),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = "UTR Badlein",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Calm, reassuring card displayed once the 120s live window transitions into self-healing
 * background verification (`PendingBackgroundReview`) so captains never worry or double-pay.
 */
@Composable
private fun PendingBackgroundReviewCard(
    state: PaymentVerificationState.PendingBackgroundReview,
    onCheckStatus: () -> Unit,
    onChangeUtr: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pending_background_review_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = PrimaryEmerald.copy(alpha = 0.09f)
        ),
        border = BorderStroke(1.5.dp, PrimaryEmerald.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = PrimaryEmerald.copy(alpha = 0.16f),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (state.isRechecking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                color = PrimaryEmerald,
                                strokeWidth = 2.5.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.CloudDone,
                                contentDescription = "Background verification active",
                                tint = PrimaryEmerald,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Verification Background Me Hai",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = PrimaryEmerald
                        ) {
                            Text(
                                text = "SAFE",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White
                                ),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "UTR: ${state.utr}",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            ),
                            color = PrimaryEmerald
                        )
                        Text(
                            text = state.selectedTier.title,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 17.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "• Screen ya app band karne par bhi UTR safe rehta hai — Home screen kholte hi pass apne-aap active ho jayega.",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onCheckStatus,
                    enabled = !state.isRechecking,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryEmerald),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("recheck_pending_utr_button")
                ) {
                    if (state.isRechecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Checking...", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Check Status Now",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Check Status Now",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                TextButton(
                    onClick = onChangeUtr,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = "UTR Badlein",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Success Celebration Card when payment is verified and app is unlocked.
 */
@Composable
private fun VerificationSuccessCard(
    successState: PaymentVerificationState.Success,
    onContinue: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("verification_success_card"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = PrimaryEmerald.copy(alpha = 0.12f)
        ),
        border = BorderStroke(2.dp, PrimaryEmerald)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = CircleShape,
                color = PrimaryEmerald,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }

            Text(
                text = "Payment Verified & App Unlocked!",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = PrimaryEmerald,
                textAlign = TextAlign.Center
            )

            if (successState.message.isNotBlank()) {
                Text(
                    text = successState.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
            }

            if (successState.wasAutoAdjusted) {
                val fromTier = successState.autoAdjustedFromRequestedTier
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = AmberAccent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auto_adjusted_tier_badge")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Sync,
                            contentDescription = "Auto-matched pass tier",
                            tint = AmberAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Plan auto-matched: ${fromTier?.title ?: "Selected plan"} \u2192 ${successState.resolvedPassTier.title} based on ₹${successState.amount} paid.",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Active Pass Plan:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = successState.resolvedPassTier.title,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryEmerald
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Amount Verified:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("₹${successState.amount} INR", fontWeight = FontWeight.Bold, color = PrimaryEmerald)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Reference / UTR:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(successState.utr, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Verification Mode:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            if (successState.isImmediate) "Scenario A (Instant Match)" else "Scenario B (Realtime Listener)",
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF0284C7)
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Access Valid Until:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val formattedExpiry = remember(successState.expiryTimestamp) {
                            GlobalAdminManager.formatDateTime(successState.expiryTimestamp)
                        }
                        Text(formattedExpiry, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Button(
                onClick = onContinue,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PrimaryEmerald),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("continue_to_app_button")
            ) {
                Icon(
                    imageVector = Icons.Default.LockOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    "Continue to Order Master",
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Error Card with dismiss & retry options.
 */
@Composable
private fun VerificationErrorCard(
    errorState: PaymentVerificationState.Error,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("verification_error_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
        ),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = "Verification Notice",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                )
            }

            Text(
                text = errorState.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Dismiss")
                }
                if (errorState.canRetry) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Retry")
                    }
                }
            }
        }
    }
}

/**
 * Explainer Card detailing how the verification architecture works.
 */
@Composable
private fun VerificationExplainerCard() {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("verification_explainer_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                    contentDescription = null,
                    tint = PrimaryEmerald,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Verification Kaise Kaam Karta Hai",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )
            }

            Text(
                text = "1. Upar diye QR code ya UPI ID par kisi bhi UPI app se pay karein.\n" +
                        "2. Payment receipt me 12-digit UTR / Ref Number dekhein (jaise 426719823451).\n" +
                        "3. Yahan number daalein. Server kuch seconds me bank confirmation match kar lega.\n" +
                        "4. Match hote hi aapka pass turant chalu ho jayega.",
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
