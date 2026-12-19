package com.example

import android.content.res.Resources
import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.repository.AppConfigRepository
import java.util.ArrayDeque
import java.util.Locale
import java.util.regex.Pattern

/**
 * Expert RideOfferParser for Order Master.
 *
 * Enforces:
 * 1. Card-Level Layout Isolation:
 *    - Identifies individual order card container nodes (ViewGroup / CardView) on the screen.
 *    - Does NOT dump all screen texts into a global list. Iterates through each container node separately
 *      so texts from Card A never mix with Card B.
 * 2. Structural Field Extraction per Card:
 *    - For each detected card container, extracts specific fields individually:
 *      * fareText: Extract ONLY the text node containing currency symbols (e.g., '₹', 'Rs', 'INR') or numeric fare patterns.
 *      * pickupText: Extract ONLY the text node containing pickup keywords or distances (e.g., "km", "Pickup").
 *      * dropText: Extract ONLY the text node containing drop keywords or drop distances.
 *      * acceptButton: Locate the specific clickable "Accept" node inside that particular card.
 * 3. Strict Data Cleanliness:
 *    - Returns strictly isolated and stored List<ParsedRideOffer>.
 *    - Prevents any string concatenation that merges different node values together before regex parsing.
 */
object RideOfferParser {

    private const val TAG = "RideOfferParser"

    // Currency pattern to identify pure fare nodes with Indian Rupee variants ('₹', '\u20B9', '\u20A8', 'Rs', 'INR')
    private val FARE_NODE_PATTERN = Pattern.compile(
        """(?:[₹\u20B9\u20A8]|Rs\.?|INR|\$)\s*(\d+(?:[.,]\d+)?)|(?:^|\s)(\d+(?:[.,]\d+)?)\s*(?:[₹\u20B9\u20A8]|Rs\.?|INR)""",
        Pattern.CASE_INSENSITIVE
    )

    // Standalone currency indicator covering all Rupee symbol variants
    private val CURRENCY_SYMBOL_PATTERN = Pattern.compile(
        """[₹\u20B9\u20A8$]|(?:\b(?:Rs\.?|INR)\b)""",
        Pattern.CASE_INSENSITIVE
    )

    // Distance pattern for isolated distance nodes (e.g., "1.2 km", "800 m", "2.8 km away")
    private val DISTANCE_PATTERN = Pattern.compile(
        """(\d+(?:[.,]\d+)?)\s*(km|m|kms|kilometer|meter)\b""",
        Pattern.CASE_INSENSITIVE
    )

    private val STANDALONE_CURRENCY_REGEX = Regex("""^(?:[₹\u20B9\u20A8\$]|Rs\.?|INR)$""", RegexOption.IGNORE_CASE)
    private val STANDALONE_NUMBER_REGEX = Regex("""^\d+(?:[.,]\d{1,2})?$""")
    private val STANDALONE_DISTANCE_UNIT_REGEX = Regex("""^(?:km|kms|kilometers?|m|meters?)$""", RegexOption.IGNORE_CASE)

    // Left-side mini-tab strip cutoff on Rapido's multi-order ("3 Orders") screen
    const val LEFT_SIDEBAR_WIDTH_RATIO = 0.22f

    // Pattern matching Rapido floating popup expansion chip ("See 1 more orders >", "View 3 more orders")
    val SEE_MORE_ORDERS_REGEX = Regex(
        """(?i)\b(?:see|view)\s+\d+\s+more\s+orders?\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Resolves effective screen width for sidebar exclusion using explicit screen width,
     * root window width, or system display metrics fallback.
     */
    fun resolveScreenWidthPx(root: AccessibilityNodeInfo?, explicitWidthPx: Int = 0): Int {
        if (explicitWidthPx > 0) return explicitWidthPx
        if (root != null) {
            val rootBounds = Rect()
            root.getBoundsInScreen(rootBounds)
            if (rootBounds.width() > 0) return rootBounds.width()
        }
        return runCatching { Resources.getSystem().displayMetrics.widthPixels }
            .getOrDefault(1080)
            .takeIf { it > 0 } ?: 1080
    }

    /**
     * Returns true when [bounds] sits inside the narrow left-side mini-tab strip
     * (`x < rapidoLeftSidebarWidthRatio`, default 22%, clamped 5%..45% of screen width)
     * on Rapido's multi-order list screen so mini-tabs are never parsed as cards
     * or merged into active order cards.
     */
    fun isLeftSidebarNode(bounds: Rect, screenWidthPx: Int): Boolean {
        if (bounds.isEmpty || screenWidthPx <= 0) return false
        val ratio = AppConfigRepository.effectiveRapidoLeftSidebarWidthRatio()
        val cutoffX = (screenWidthPx * ratio).toInt()
        if (cutoffX <= 0) return false
        val maxSidebarWidth = (screenWidthPx * (ratio + 0.08f).coerceAtMost(0.55f)).toInt()
        return bounds.right <= cutoffX ||
            (bounds.centerX() < cutoffX && bounds.width() < maxSidebarWidth)
    }

    /**
     * Returns true when [bounds] belongs to a single full-width / left-aligned card
     * (e.g., Rapido's floating popup dialog over other apps or the "1 Order" screen),
     * where the card itself starts near the left edge (<= 16% screen width) and spans
     * >= 72% of screen width. Such single cards have NO left mini-tab sidebar inside them,
     * so fares ("₹55", "₹82") and distances ("0.1 km") near the left edge must be parsed.
     */
    private fun isFullWidthSingleCardBounds(bounds: Rect, screenWidthPx: Int): Boolean {
        if (bounds.isEmpty || screenWidthPx <= 0) return false
        val maxLeftX = (screenWidthPx * 0.16f).toInt()
        val minWidthPx = (screenWidthPx * 0.68f).toInt()
        return bounds.left <= maxLeftX &&
            bounds.width() >= minWidthPx &&
            bounds.height() >= 100
    }

    private fun shouldExcludeLeftSidebarInside(
        node: AccessibilityNodeInfo,
        bounds: Rect,
        screenWidthPx: Int
    ): Boolean {
        if (screenWidthPx <= 0) return false
        if (isMultiRowCollection(node) || hasChildCardViews(node)) return true
        if (bounds.isEmpty) {
            return isAggregateCollectionContainer(node)
        }
        if (isFullWidthSingleCardBounds(bounds, screenWidthPx)) return false
        if (!isAggregateCollectionContainer(node) &&
            bounds.width() >= (screenWidthPx * 0.45f).toInt() &&
            bounds.height() >= 100
        ) {
            return false
        }
        // Isolated right-pane card on multi-order ("3 Orders") screens already sits to the right
        // of the left mini-tab strip; never drop its own left-aligned fare/distance nodes.
        val startsRightOfSidebar = bounds.left >= (screenWidthPx * 0.14f).toInt() &&
            bounds.width() >= (screenWidthPx * 0.45f).toInt()
        if (startsRightOfSidebar) return false
        return true
    }

    fun isSeeMoreOrdersText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > 80) return false
        if (isRejectAction(trimmed) || RapidoAccessibilityService.CHAT_OR_NOTIFICATION_REGEX.containsMatchIn(trimmed)) {
            return false
        }
        if (SEE_MORE_ORDERS_REGEX.containsMatchIn(trimmed)) return true
        val configuredKeywords = AppConfigRepository.effectiveRapidoSeeMoreOrdersKeywords()
        if (configuredKeywords.isEmpty()) return false
        if (configuredKeywords.all { kw -> trimmed.contains(kw, ignoreCase = true) }) {
            return true
        }
        return configuredKeywords.any { kw ->
            (kw.length >= 6 || kw.contains(' ')) && trimmed.contains(kw, ignoreCase = true)
        }
    }

    /**
     * Searches a window root for Rapido's "See N more orders >" expansion chip so the service
     * can optionally open the full order list when the top floating popup fails filters.
     */
    fun findSeeMoreOrdersNode(
        root: AccessibilityNodeInfo,
        screenWidthPx: Int = 0
    ): AccessibilityNodeInfo? {
        val effectiveWidth = resolveScreenWidthPx(root, screenWidthPx)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        @Suppress("DEPRECATION")
        queue.add(AccessibilityNodeInfo.obtain(root))

        val startTime = System.currentTimeMillis()
        val timeoutMs = 100L

        try {
            while (queue.isNotEmpty()) {
                if (System.currentTimeMillis() - startTime > timeoutMs) break
                val node = queue.removeFirst()
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                if (isLeftSidebarNode(bounds, effectiveWidth)) {
                    recycleNode(node)
                    continue
                }

                val text = (node.text?.toString() ?: "").trim()
                val desc = (node.contentDescription?.toString() ?: "").trim()
                if (isSeeMoreOrdersText(text) || isSeeMoreOrdersText(desc)) {
                    val target = if (node.isClickable && node.isEnabled) {
                        node
                    } else {
                        val clickableParent = findClickableParent(node)
                        if (clickableParent != null) {
                            recycleNode(node)
                            clickableParent
                        } else {
                            node
                        }
                    }
                    while (queue.isNotEmpty()) {
                        recycleNode(queue.removeFirst())
                    }
                    return target
                }

                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = node.getChild(i)
                    if (child != null) {
                        queue.add(child)
                    }
                }
                recycleNode(node)
            }
        } finally {
            while (queue.isNotEmpty()) {
                recycleNode(queue.removeFirst())
            }
        }
        return null
    }

    /**
     * Parses all distinct order cards across the given candidate window roots.
     * Ensures strict card isolation and excludes the left-side mini-tab strip (`x < 22%` width).
     */
    fun parseCards(
        rootWindows: List<AccessibilityNodeInfo>,
        screenWidthPx: Int = 0
    ): List<ParsedRideOffer> {
        val parsedOffers = mutableListOf<ParsedRideOffer>()
        val seenCardKeys = mutableSetOf<String>()

        for (root in rootWindows) {
            val effectiveWidth = resolveScreenWidthPx(root, screenWidthPx)
            val cardContainers = findCardContainers(root, effectiveWidth)
            for (container in cardContainers) {
                try {
                    val offer = parseCardContainer(container, effectiveWidth)
                    if (offer != null) {
                        val deduplicationKey = offer.id
                        if (!seenCardKeys.contains(deduplicationKey)) {
                            seenCardKeys.add(deduplicationKey)
                            parsedOffers.add(offer)
                        }
                    }
                } finally {
                    recycleNode(container)
                }
            }
        }

        return parsedOffers
    }

    /**
     * Identifies individual order card container nodes on the screen.
     * Searches for ViewGroup/CardView containers that enclose individual ride offers
     * while ignoring Rapido's left-side mini-tab sidebar (`x < 22%` screen width).
     */
    fun findCardContainers(
        root: AccessibilityNodeInfo,
        screenWidthPx: Int = 0
    ): List<AccessibilityNodeInfo> {
        val effectiveWidth = resolveScreenWidthPx(root, screenWidthPx)
        val containers = mutableListOf<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        @Suppress("DEPRECATION")
        queue.add(AccessibilityNodeInfo.obtain(root))

        val startTime = System.currentTimeMillis()
        val timeoutMs = 350L

        try {
            while (queue.isNotEmpty()) {
                if (System.currentTimeMillis() - startTime > timeoutMs) {
                    break
                }

                val current = queue.removeFirst()

                // Exclude narrow left-side mini-tab strip on multi-order ("3 Orders") screens
                val currentBounds = Rect()
                current.getBoundsInScreen(currentBounds)
                if (isLeftSidebarNode(currentBounds, effectiveWidth)) {
                    recycleNode(current)
                    continue
                }

                // Check if current node is an isolated order card container
                if (isOrderCardContainer(current, effectiveWidth)) {
                    containers.add(current)
                    // CRITICAL LAYOUT ISOLATION: Do not descend into children of this container
                    // to prevent sub-layouts from being falsely treated as separate cards.
                    continue
                }

                // Descend into children
                val childCount = current.childCount
                for (i in 0 until childCount) {
                    val child = current.getChild(i)
                    if (child != null) {
                        queue.add(child)
                    }
                }
                recycleNode(current)
            }
        } finally {
            while (queue.isNotEmpty()) {
                recycleNode(queue.removeFirst())
            }
        }

        // Priority 2: Accept-anchored bottom-up fallback for pure Jetpack Compose hierarchies
        // (zero CardView / zero viewIdResourceName / non-standard bounds) when top-down scan
        // finds 0 cards or misses cards that have distinct Accept actions.
        val needsBottomUpFallback = if (containers.isEmpty()) {
            true
        } else {
            countAcceptNodesInSubtree(root, maxCount = containers.size + 1, screenWidthPx = effectiveWidth) > containers.size
        }
        if (needsBottomUpFallback) {
            val fallbackContainers = findCardContainersFromAcceptNodes(root, effectiveWidth)
            if (containers.isEmpty()) {
                containers.addAll(fallbackContainers)
            } else if (fallbackContainers.isNotEmpty()) {
                val existingBounds = containers.map { node ->
                    Rect().also { node.getBoundsInScreen(it) }
                }
                for (candidate in fallbackContainers) {
                    val candidateBounds = Rect()
                    candidate.getBoundsInScreen(candidateBounds)
                    val overlapsExisting = if (!candidateBounds.isEmpty) {
                        existingBounds.any { eb -> !eb.isEmpty && Rect.intersects(eb, candidateBounds) }
                    } else {
                        containers.any { it == candidate }
                    }
                    if (!overlapsExisting) {
                        containers.add(candidate)
                    } else {
                        recycleNode(candidate)
                    }
                }
            }
        }

        // Fallback: If no explicit card container or bottom-up match was found, verify root only has one accept action
        if (containers.isEmpty()) {
            val acceptCount = countAcceptNodesInSubtree(root, maxCount = 2, screenWidthPx = effectiveWidth)
            if (acceptCount == 1) {
                val rootBounds = Rect()
                root.getBoundsInScreen(rootBounds)
                val excludeSidebar = shouldExcludeLeftSidebarInside(root, rootBounds, effectiveWidth)
                val acceptNode = findAcceptNodeInSubtree(root, effectiveWidth, excludeLeftSidebar = excludeSidebar)
                val hasFare = containsFareInSubtree(root, effectiveWidth, excludeLeftSidebar = excludeSidebar) ||
                    (!hasChildCardViews(root) && !isAggregateCollectionContainer(root) && containsFareInSubtree(root, effectiveWidth, excludeLeftSidebar = false))
                try {
                    if (acceptNode != null && hasFare) {
                        @Suppress("DEPRECATION")
                        containers.add(AccessibilityNodeInfo.obtain(root))
                    }
                } finally {
                    if (acceptNode != null) {
                        recycleNode(acceptNode)
                    }
                }
            }
        }

        return containers
    }

    /**
     * Bottom-up Accept-anchored fallback for pure Jetpack Compose hierarchies with zero CardView
     * or viewIdResourceName. Locates all non-sidebar, non-reject Accept nodes and walks upward
     * up to 12 ancestor levels to pick the smallest (tightest) enclosing card container holding
     * exactly 1 Accept action, a fare indicator, and at least one distance pattern.
     */
    @androidx.annotation.VisibleForTesting
    internal fun findCardContainersFromAcceptNodes(
        root: AccessibilityNodeInfo,
        screenWidthPx: Int = 0
    ): List<AccessibilityNodeInfo> {
        val effectiveWidth = resolveScreenWidthPx(root, screenWidthPx)
        val acceptNodes = collectAcceptNodesInSubtree(root, effectiveWidth)
        if (acceptNodes.isEmpty()) return emptyList()

        val selectedContainers = mutableListOf<AccessibilityNodeInfo>()
        val seenBoundsKeys = mutableSetOf<String>()
        val maxAncestorLevels = 20

        try {
            for (acceptNode in acceptNodes) {
                var currentParent: AccessibilityNodeInfo? = acceptNode.parent
                var depth = 0
                var selectedContainer: AccessibilityNodeInfo? = null
                var matched = false

                try {
                    while (currentParent != null && depth < maxAncestorLevels) {
                        if (!isMultiRowCollection(currentParent) && !hasChildCardViews(currentParent)) {
                            val parentBounds = Rect()
                            currentParent.getBoundsInScreen(parentBounds)
                            if (!isLeftSidebarNode(parentBounds, effectiveWidth)) {
                                val excludeSidebarInside = shouldExcludeLeftSidebarInside(
                                    currentParent,
                                    parentBounds,
                                    effectiveWidth
                                )
                                val acceptCount = countAcceptNodesInSubtree(
                                    currentParent,
                                    maxCount = 2,
                                    screenWidthPx = effectiveWidth,
                                    excludeLeftSidebar = excludeSidebarInside
                                )
                                if (acceptCount >= 2) {
                                    // Merged into a multi-card ancestor; no higher ancestor can be a single card
                                    break
                                }
                                val isSafeSingleScrollable = !isAggregateCollectionContainer(currentParent) ||
                                    !hasChildCollectionOrSingleCard(currentParent, effectiveWidth)
                                if (acceptCount == 1 &&
                                    isSafeSingleScrollable &&
                                    containsFareInSubtree(currentParent, effectiveWidth, excludeLeftSidebar = excludeSidebarInside) &&
                                    containsDistanceInSubtree(currentParent, effectiveWidth, excludeLeftSidebar = excludeSidebarInside)
                                ) {
                                    selectedContainer = currentParent
                                    matched = true
                                    break
                                }
                            }
                        }

                        val nextParent = currentParent.parent
                        recycleNode(currentParent)
                        currentParent = nextParent
                        depth++
                    }
                } finally {
                    if (!matched) {
                        recycleNode(currentParent)
                    }
                }

                if (selectedContainer != null) {
                    val containerBounds = Rect()
                    selectedContainer.getBoundsInScreen(containerBounds)
                    val isDuplicate = if (!containerBounds.isEmpty) {
                        val boundsKey = "${containerBounds.left}_${containerBounds.top}_${containerBounds.right}_${containerBounds.bottom}"
                        !seenBoundsKeys.add(boundsKey) || selectedContainers.any { it == selectedContainer }
                    } else {
                        selectedContainers.any { it == selectedContainer }
                    }

                    if (isDuplicate) {
                        recycleNode(selectedContainer)
                    } else {
                        selectedContainers.add(selectedContainer)
                    }
                }
            }
        } finally {
            for (acceptNode in acceptNodes) {
                recycleNode(acceptNode)
            }
        }

        return selectedContainers
    }

    private fun collectAcceptNodesInSubtree(
        root: AccessibilityNodeInfo,
        screenWidthPx: Int = 0
    ): List<AccessibilityNodeInfo> {
        val results = mutableListOf<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        @Suppress("DEPRECATION")
        queue.add(AccessibilityNodeInfo.obtain(root))

        val startTime = System.currentTimeMillis()
        val timeoutMs = maxOf(250L, RapidoAccessibilityService.MAX_TRAVERSAL_TIMEOUT_MS)

        try {
            while (queue.isNotEmpty()) {
                if (System.currentTimeMillis() - startTime > timeoutMs) {
                    break
                }
                val node = queue.removeFirst()
                var keepNode = false
                try {
                    if (screenWidthPx > 0) {
                        val b = Rect()
                        node.getBoundsInScreen(b)
                        if (isLeftSidebarNode(b, screenWidthPx)) {
                            continue
                        }
                    }

                    val text = node.text?.toString() ?: ""
                    val desc = node.contentDescription?.toString() ?: ""
                    val viewId = node.viewIdResourceName ?: ""

                    val isRejectNode = isRapidoRejectId(viewId) || isRejectAction(text) || isRejectAction(desc)
                    if (!isRejectNode && (isRapidoAcceptId(viewId) || isAcceptAction(text) || isAcceptAction(desc))) {
                        results.add(node)
                        keepNode = true
                        // Do not descend into an already-matched Accept button's child label
                        continue
                    }

                    val childCount = node.childCount
                    for (i in 0 until childCount) {
                        val child = node.getChild(i)
                        if (child != null) {
                            queue.add(child)
                        }
                    }
                } finally {
                    if (!keepNode) {
                        recycleNode(node)
                    }
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                recycleNode(queue.removeFirst())
            }
        }

        return results
    }

    /**
     * Counts the number of accept buttons in a subtree up to maxCount (excluding left sidebar).
     */
    fun countAcceptNodesInSubtree(
        root: AccessibilityNodeInfo,
        maxCount: Int = 2,
        screenWidthPx: Int = 0,
        excludeLeftSidebar: Boolean = true
    ): Int {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        @Suppress("DEPRECATION")
        queue.add(AccessibilityNodeInfo.obtain(root))

        var count = 0
        val startTime = System.currentTimeMillis()
        val timeoutMs = 150L

        try {
            while (queue.isNotEmpty()) {
                if (System.currentTimeMillis() - startTime > timeoutMs) {
                    break
                }
                val node = queue.removeFirst()
                try {
                    if (excludeLeftSidebar && screenWidthPx > 0) {
                        val b = Rect()
                        node.getBoundsInScreen(b)
                        if (isLeftSidebarNode(b, screenWidthPx)) {
                            continue
                        }
                    }

                    val text = node.text?.toString() ?: ""
                    val desc = node.contentDescription?.toString() ?: ""
                    val viewId = node.viewIdResourceName ?: ""

                    val isRejectNode = isRapidoRejectId(viewId) || isRejectAction(text) || isRejectAction(desc)
                    if (!isRejectNode && (isRapidoAcceptId(viewId) || isAcceptAction(text) || isAcceptAction(desc))) {
                        count++
                        if (count >= maxCount) {
                            return count
                        }
                        // Do not descend into child labels of an already-counted Accept button
                        continue
                    }

                    val childCount = node.childCount
                    for (i in 0 until childCount) {
                        val child = node.getChild(i)
                        if (child != null) {
                            queue.add(child)
                        }
                    }
                } finally {
                    recycleNode(node)
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                recycleNode(queue.removeFirst())
            }
        }
        return count
    }

    /**
     * Checks if this node directly contains child card view elements.
     */
    private fun hasChildCardViews(node: AccessibilityNodeInfo): Boolean {
        val childCount = node.childCount
        for (i in 0 until childCount) {
            val child = node.getChild(i) ?: continue
            val cClass = (child.className?.toString() ?: "").lowercase(Locale.ROOT)
            val cId = (child.viewIdResourceName ?: "").lowercase(Locale.ROOT)
            val isCard = cClass.contains("cardview") ||
                    cId.contains("order_card") ||
                    cId.contains("ride_card") ||
                    cId.contains("offer_item") ||
                    cId.contains("item_ride_offer")
            recycleNode(child)
            if (isCard) return true
        }
        return false
    }

    private fun isMultiRowCollection(node: AccessibilityNodeInfo): Boolean {
        val className = (node.className?.toString() ?: "").lowercase(Locale.ROOT)
        if (className.contains("recyclerview") ||
            className.contains("listview") ||
            className.contains("gridview") ||
            className.contains("viewpager")
        ) {
            return true
        }
        val collInfo = try { node.collectionInfo } catch (_: Exception) { null }
        return collInfo != null && (collInfo.rowCount > 1 || collInfo.columnCount > 1)
    }

    private fun isAggregateCollectionContainer(node: AccessibilityNodeInfo): Boolean {
        if (isMultiRowCollection(node)) {
            return true
        }
        val className = (node.className?.toString() ?: "").lowercase(Locale.ROOT)
        if (className.contains("scrollview")) {
            return true
        }
        return node.isScrollable
    }

    /**
     * Returns true if any direct child of [node] is a scrollable/collection container
     * (e.g., Compose LazyColumn, RecyclerView) OR already encloses the full single card
     * (1 Accept action + fare), indicating [node] is an outer screen/dialog wrapper rather
     * than the isolated card itself.
     */
    private fun hasChildCollectionOrSingleCard(
        node: AccessibilityNodeInfo,
        screenWidthPx: Int
    ): Boolean {
        val childCount = node.childCount
        for (i in 0 until childCount) {
            val child = node.getChild(i) ?: continue
            try {
                if (isAggregateCollectionContainer(child)) {
                    return true
                }
                if (child.childCount >= 2) {
                    val childBounds = Rect()
                    child.getBoundsInScreen(childBounds)
                    if (screenWidthPx > 0 && isLeftSidebarNode(childBounds, screenWidthPx)) {
                        continue
                    }
                    if (!childBounds.isEmpty && childBounds.width() > 250 && childBounds.height() >= 100) {
                        val childExcludeSidebar = shouldExcludeLeftSidebarInside(child, childBounds, screenWidthPx)
                        val childAccepts = countAcceptNodesInSubtree(
                            child,
                            maxCount = 2,
                            screenWidthPx = screenWidthPx,
                            excludeLeftSidebar = childExcludeSidebar
                        )
                        if (childAccepts >= 1 && containsFareInSubtree(child, screenWidthPx, excludeLeftSidebar = childExcludeSidebar)) {
                            return true
                        }
                    }
                }
            } finally {
                recycleNode(child)
            }
        }
        return false
    }

    /**
     * Checks if a node qualifies as an individual order card container.
     * Enforces strict layout boundary isolation so containers of multiple cards are never merged
     * and left-side mini-tab strips (`x < 22%` width) are excluded.
     */
    fun isOrderCardContainer(
        node: AccessibilityNodeInfo,
        screenWidthPx: Int = 0
    ): Boolean {
        val viewId = (node.viewIdResourceName ?: "").lowercase(Locale.ROOT)
        val className = (node.className?.toString() ?: "").lowercase(Locale.ROOT)

        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (screenWidthPx > 0 && isLeftSidebarNode(bounds, screenWidthPx)) {
            return false
        }

        // Fast-skip leaf nodes, tiny elements, multi-row lists, or containers with child card views
        if (node.childCount == 0) {
            return false
        }
        if (!bounds.isEmpty && (bounds.width() < 200 || bounds.height() < 80)) {
            return false
        }
        if (isMultiRowCollection(node) || hasChildCardViews(node)) {
            return false
        }

        val excludeSidebarInside = shouldExcludeLeftSidebarInside(node, bounds, screenWidthPx)

        // An aggregate layout holding multiple Accept buttons must NEVER be treated as a single card container
        val acceptCount = countAcceptNodesInSubtree(
            node,
            maxCount = 2,
            screenWidthPx = screenWidthPx,
            excludeLeftSidebar = excludeSidebarInside
        )
        if (acceptCount > 1) {
            return false
        }

        val cardIdKeywords = listOf(
            "order_card",
            "ride_card",
            "ride_request",
            "request_dialog",
            "incoming_order",
            "order_layout",
            "card_order",
            "bottom_sheet_order",
            "offer_item",
            "ride_item",
            "order_view",
            "item_ride_offer",
            "layout_order",
            "dialog_order",
            "offer_card_view"
        )
        val isCardKeywordMatch = cardIdKeywords.any { viewId.contains(it) }
        val isCardViewClass = className.contains("cardview") || className.contains("materialcardview")

        // Skip expensive child-collection scan on non-card generic containers with zero Accept buttons
        if (acceptCount == 0 && !isCardKeywordMatch && !isCardViewClass) {
            return false
        }

        // Reject scrollable containers when they hold zero Accept actions or wrap sub-collections/cards
        // (while still allowing a single scrollable floating popup card with 1 Accept action).
        val isScrollableContainer = isAggregateCollectionContainer(node)
        if (isScrollableContainer && acceptCount == 0) {
            return false
        }

        // An outer container holding an inner scrollable collection or already-complete card wrapper
        // must NEVER swallow its children as a single card container.
        if (hasChildCollectionOrSingleCard(node, screenWidthPx)) {
            return false
        }

        // 1. Explicit Rapido Order Card Container view IDs (must actually enclose 1 Accept action or fare,
        //    so empty header/wrapper views matching "order_view"/"order_layout" never swallow real cards)
        if (isCardKeywordMatch) {
            if (acceptCount == 1 || containsFareInSubtree(node, screenWidthPx, excludeLeftSidebar = excludeSidebarInside)) {
                return true
            }
        }

        // 2. ClassName is a CardView or MaterialCardView with children
        if (isCardViewClass) {
            val hasAccept = findAcceptNodeInSubtree(node, screenWidthPx, excludeLeftSidebar = excludeSidebarInside)
            if (hasAccept != null) {
                recycleNode(hasAccept)
                return true
            }
        }

        // 3. Isolated ViewGroup that directly bounds exactly one Accept button and contains a Fare symbol
        if (node.childCount >= 2 && acceptCount == 1) {
            if (bounds.isEmpty || (bounds.width() > 250 && bounds.height() >= 100)) {
                if (containsFareInSubtree(node, screenWidthPx, excludeLeftSidebar = excludeSidebarInside)) {
                    return true
                }
            }
        }

        return false
    }

    /**
     * Extracts structural fields strictly from within the boundaries of a single card container.
     * Texts from other cards and left-sidebar mini-tabs are NEVER visited.
     */
    fun parseCardContainer(
        container: AccessibilityNodeInfo,
        screenWidthPx: Int = 0
    ): ParsedRideOffer? {
        val cardBounds = Rect()
        container.getBoundsInScreen(cardBounds)
        if (screenWidthPx > 0 && isLeftSidebarNode(cardBounds, screenWidthPx)) {
            return null
        }

        var fareText = ""
        var pickupText = ""
        var dropText = ""
        var pickupLocationText = ""
        var dropLocationText = ""
        var acceptButtonByViewId: AccessibilityNodeInfo? = null
        var acceptButtonByText: AccessibilityNodeInfo? = null

        val containerHasMultipleAccepts = countAcceptNodesInSubtree(
            container,
            maxCount = 2,
            screenWidthPx = screenWidthPx
        ) > 1
        // Inside an isolated full-width card (popup dialog / "1 Order"), left-edge nodes hold fares/distances,
        // not a sidebar tab strip — unless this container unexpectedly spans multiple cards/collections.
        val excludeLeftSidebarInCard = containerHasMultipleAccepts ||
            shouldExcludeLeftSidebarInside(container, cardBounds, screenWidthPx)

        // Collect all distinct text nodes strictly inside this card container in pre-order DFS
        // so deeply nested Jetpack Compose cards preserve visual top-to-bottom reading order.
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        @Suppress("DEPRECATION")
        stack.addFirst(AccessibilityNodeInfo.obtain(container))
        var isRootNode = true

        val candidateDistanceTexts = mutableListOf<String>()
        val allNodeTexts = mutableListOf<String>()

        val startTime = System.currentTimeMillis()
        val timeoutMs = 250L
        var fareFromStrikethroughView = false
        var pendingCurrencyPrefix: String? = null
        var pendingPlusPrefix = false
        var pendingDistanceNumber: String? = null

        try {
            while (stack.isNotEmpty()) {
                if (System.currentTimeMillis() - startTime > timeoutMs) {
                    break
                }

                val node = stack.removeFirst()
                val currentIsRoot = isRootNode
                isRootNode = false

                try {
                    // Strict layout boundary isolation: Never traverse into the left-side mini-tab strip
                    // (`x < 22%` width) when present, and skip nested child card containers if container spans >1 card.
                    if (!currentIsRoot) {
                        if (excludeLeftSidebarInCard && screenWidthPx > 0) {
                            val nodeBounds = Rect()
                            node.getBoundsInScreen(nodeBounds)
                            if (isLeftSidebarNode(nodeBounds, screenWidthPx)) {
                                continue
                            }
                        }
                        if (containerHasMultipleAccepts && isOrderCardContainer(node, screenWidthPx)) {
                            continue
                        }
                    }

                    val text = TextAnalysisEngine.normalizeUnicodeWhitespace(node.text?.toString() ?: "").trim()
                    val desc = TextAnalysisEngine.normalizeUnicodeWhitespace(node.contentDescription?.toString() ?: "").trim()
                    val viewId = (node.viewIdResourceName ?: "").lowercase(Locale.ROOT)
                    val effectiveText = if (text.isNotEmpty()) text else desc

                    // Skip informational tip-badge phrases (e.g., "Customer added ₹10.0 extra")
                    // so tips already included on the main fare line are never double-counted or treated as locations.
                    val isTipNoise = TextAnalysisEngine.isTipBadgeNoise(effectiveText)
                    if (effectiveText.isNotEmpty() && !isTipNoise) {
                        allNodeTexts.add(effectiveText)
                    }

                    // Handle split Compose text nodes: e.g. "₹" + "55", "+" + "₹10" / "10", and "1.2" + "km"
                    var mergedFareCandidate: String? = null
                    var mergedDistanceCandidate: String? = null
                    if (effectiveText.isNotEmpty() && !isTipNoise) {
                        if (pendingCurrencyPrefix != null) {
                            if (STANDALONE_NUMBER_REGEX.matches(effectiveText)) {
                                mergedFareCandidate = if (pendingPlusPrefix) {
                                    "+ ${pendingCurrencyPrefix}$effectiveText"
                                } else {
                                    "${pendingCurrencyPrefix}$effectiveText"
                                }
                                pendingCurrencyPrefix = null
                                pendingPlusPrefix = false
                            } else if (!STANDALONE_CURRENCY_REGEX.matches(effectiveText)) {
                                pendingCurrencyPrefix = null
                                pendingPlusPrefix = false
                            }
                        } else if (pendingPlusPrefix) {
                            if (STANDALONE_CURRENCY_REGEX.matches(effectiveText)) {
                                pendingCurrencyPrefix = effectiveText
                            } else if (STANDALONE_NUMBER_REGEX.matches(effectiveText)) {
                                mergedFareCandidate = "+ ₹$effectiveText"
                                pendingPlusPrefix = false
                            } else if (matchesFareIndicator(effectiveText)) {
                                mergedFareCandidate = "+ $effectiveText"
                                pendingPlusPrefix = false
                            } else {
                                pendingPlusPrefix = false
                            }
                        } else if (STANDALONE_CURRENCY_REGEX.matches(effectiveText)) {
                            pendingCurrencyPrefix = effectiveText
                        } else if (effectiveText == "+") {
                            pendingPlusPrefix = true
                        }

                        if (pendingDistanceNumber != null) {
                            if (STANDALONE_DISTANCE_UNIT_REGEX.matches(effectiveText)) {
                                mergedDistanceCandidate = "$pendingDistanceNumber $effectiveText"
                            }
                            pendingDistanceNumber = null
                        } else if (STANDALONE_NUMBER_REGEX.matches(effectiveText) && mergedFareCandidate == null) {
                            pendingDistanceNumber = effectiveText
                        }
                    }

                    // 1. Locate Accept Button strictly inside this card's bounds:
                    //    Priority 1: viewIdResourceName match against rapidoAcceptViewIds (works for all regional languages)
                    //    Priority 2: Localized/English text match against rapidoAcceptButtonKeywords
                    //    Always exclude any node matching rapidoRejectKeywords or reject view IDs.
                    val isRejectNode = isRapidoRejectId(viewId) || isRejectAction(text) || isRejectAction(desc)
                    if (!isTipNoise && !isRejectNode) {
                        val matchedByViewId = isRapidoAcceptId(viewId)
                        val matchedByText = !matchedByViewId && (isAcceptAction(text) || isAcceptAction(desc))
                        if ((matchedByViewId && acceptButtonByViewId == null) ||
                            (matchedByText && acceptButtonByViewId == null && acceptButtonByText == null)
                        ) {
                            val candidateAccept = resolveClickableAcceptWithinCard(node, cardBounds)
                            if (matchedByViewId) {
                                acceptButtonByViewId = candidateAccept
                                // Release any lower-priority text candidate now that an authoritative viewId matched
                                acceptButtonByText?.let { recycleNode(it) }
                                acceptButtonByText = null
                            } else {
                                acceptButtonByText = candidateAccept
                            }
                        }
                    }

                    // 2. Extract Fare Node (Currency symbol or fare pattern; ignores tip badge noise & bare "₹" without digits)
                    val fareInput = mergedFareCandidate ?: effectiveText
                    val isStandaloneBareCurrency = mergedFareCandidate == null && STANDALONE_CURRENCY_REGEX.matches(effectiveText)
                    if (!isTipNoise && !isStandaloneBareCurrency && isFareNode(fareInput, viewId)) {
                        val isLikelyOldOrStrike = viewId.contains("strike") ||
                            viewId.contains("old") ||
                            viewId.contains("original")
                        val isExplicitPrimaryFare = viewId.contains("boost") ||
                            viewId.contains("final") ||
                            viewId.contains("total") ||
                            fareInput.contains("BOOST", ignoreCase = true) ||
                            fareInput.contains("AUTO", ignoreCase = true) ||
                            fareInput.contains("BIKE", ignoreCase = true) ||
                            fareInput.contains("CAB", ignoreCase = true) ||
                            fareInput.contains("PARCEL", ignoreCase = true)

                        if (fareText.isEmpty() || !matchesFareIndicator(fareText) || extractFareValue(fareText).first == null) {
                            fareText = fareInput
                            fareFromStrikethroughView = isLikelyOldOrStrike
                        } else if (fareInput.startsWith("+") && !fareText.contains(fareInput) && !fareText.contains("+")) {
                            // Complementary bonus/tip within the same card boundary (e.g., "₹55" + "+ ₹10")
                            fareText = "$fareText $fareInput"
                        } else if (!fareText.startsWith("+") && !isLikelyOldOrStrike &&
                            (fareFromStrikethroughView || isExplicitPrimaryFare) &&
                            matchesFareIndicator(fareInput)
                        ) {
                            fareText = fareInput
                            fareFromStrikethroughView = false
                        }
                    }

                    // 3. Extract Pickup Node
                    if (!isTipNoise && pickupText.isEmpty() && isPickupNode(effectiveText, viewId)) {
                        pickupText = effectiveText
                    }

                    // 4. Extract Drop Node
                    if (!isTipNoise && dropText.isEmpty() && isDropNode(effectiveText, viewId)) {
                        dropText = effectiveText
                    }

                    // 5. Track standalone distance strings (including split "1.2" + "km") for positional assignment
                    val distanceCandidate = mergedDistanceCandidate ?: effectiveText
                    if (!isTipNoise && matchesDistancePattern(distanceCandidate) &&
                        (mergedDistanceCandidate != null || !isFareNode(distanceCandidate, viewId))
                    ) {
                        if (!candidateDistanceTexts.contains(distanceCandidate)) {
                            candidateDistanceTexts.add(distanceCandidate)
                        }
                    }

                    // 6. Extract Location Labels
                    if (!isTipNoise && isPickupLocationNode(effectiveText, viewId) && pickupLocationText.isEmpty()) {
                        pickupLocationText = cleanLocation(effectiveText)
                    }
                    if (!isTipNoise && isDropLocationNode(effectiveText, viewId) && dropLocationText.isEmpty()) {
                        dropLocationText = cleanLocation(effectiveText)
                    }

                    val childCount = node.childCount
                    for (i in childCount - 1 downTo 0) {
                        val child = node.getChild(i)
                        if (child != null) {
                            stack.addFirst(child)
                        }
                    }
                } finally {
                    recycleNode(node)
                }
            }
        } finally {
            while (stack.isNotEmpty()) {
                recycleNode(stack.removeFirst())
            }
        }

        val acceptButtonNode = acceptButtonByViewId ?: acceptButtonByText
        if (acceptButtonByViewId != null && acceptButtonByText != null) {
            recycleNode(acceptButtonByText)
        }

        // Positional fallback for distance if not explicitly labeled with "Pickup" or "Drop"
        if (pickupText.isEmpty() && candidateDistanceTexts.isNotEmpty()) {
            pickupText = candidateDistanceTexts[0]
        }
        if (dropText.isEmpty() && candidateDistanceTexts.size > 1) {
            dropText = candidateDistanceTexts[1]
        }

        // If no fareText found, card cannot be a valid ride offer
        if (fareText.isEmpty()) {
            acceptButtonNode?.let { recycleNode(it) }
            return null
        }

        // Extract numeric fare value strictly from fareText
        val (totalFare, breakdown) = extractFareValue(fareText)
        if (totalFare == null || !TextAnalysisEngine.isValidRapidoFare(totalFare)) {
            acceptButtonNode?.let { recycleNode(it) }
            return null
        }

        // Extract numeric pickup distance strictly from pickupText
        val pickupDistance = extractDistanceValue(pickupText)
        // Extract numeric drop distance strictly from dropText
        val dropDistance = extractDistanceValue(dropText)

        // At least one distance must be detected
        if (pickupDistance == null && dropDistance == null) {
            acceptButtonNode?.let { recycleNode(it) }
            return null
        }

        // Structured location extraction fallback from node tree order (e.g. Rapido cards without explicit viewId)
        if (pickupLocationText.isEmpty() || dropLocationText.isEmpty()) {
            val (structPickup, structDrop) = extractStructuredLocations(allNodeTexts)
            if (pickupLocationText.isEmpty() && structPickup.isNotEmpty()) {
                pickupLocationText = structPickup
            }
            if (dropLocationText.isEmpty() && structDrop.isNotEmpty()) {
                dropLocationText = structDrop
            }
        }
        if (pickupLocationText.isEmpty() || dropLocationText.isEmpty()) {
            val fromNodes = TextAnalysisEngine.parseTargetOfferFromNodes(allNodeTexts)
            if (fromNodes != null) {
                if (pickupLocationText.isEmpty() && fromNodes.pickupLocation.isNotEmpty()) {
                    pickupLocationText = fromNodes.pickupLocation
                }
                if (dropLocationText.isEmpty() && fromNodes.dropLocation.isNotEmpty()) {
                    dropLocationText = fromNodes.dropLocation
                }
            }
        }

        val targetOffer = TargetRideOffer(
            fare = totalFare,
            pickupDistance = pickupDistance ?: 0.0,
            pickupLocation = pickupLocationText,
            dropDistance = dropDistance ?: 0.0,
            dropLocation = dropLocationText
        )

        val pickupClean = pickupLocationText.trim().replace(Regex("[^a-zA-Z0-9]"), "").lowercase(Locale.ROOT).take(12)
        val dropClean = dropLocationText.trim().replace(Regex("[^a-zA-Z0-9]"), "").lowercase(Locale.ROOT).take(12)
        val pickupDistStr = String.format(Locale.US, "%.1f", pickupDistance ?: 0.0)
        val dropDistStr = String.format(Locale.US, "%.1f", dropDistance ?: 0.0)
        val uniqueCardId = "card_${totalFare.toInt()}_${pickupDistStr}_${dropDistStr}_${pickupClean}_${dropClean}"

        return ParsedRideOffer(
            rawText = allNodeTexts.joinToString(" • "),
            totalFare = totalFare,
            fareBreakdown = breakdown,
            pickupDistanceKm = pickupDistance,
            dropDistanceKm = dropDistance,
            hasAcceptButton = acceptButtonNode != null,
            targetOffer = targetOffer,
            fareText = fareText,
            pickupText = pickupText,
            dropText = dropText,
            acceptButton = acceptButtonNode,
            cardId = uniqueCardId,
            bounds = cardBounds
        )
    }

    // =========================================================================================
    // FIELD IDENTIFICATION HELPERS
    // =========================================================================================

    private fun matchesFareIndicator(text: String): Boolean {
        val normalized = TextAnalysisEngine.normalizeUnicodeWhitespace(text)
        if (normalized.isEmpty() || TextAnalysisEngine.isTipBadgeNoise(normalized)) return false
        return CURRENCY_SYMBOL_PATTERN.matcher(normalized).find()
    }

    private fun matchesDistancePattern(text: String): Boolean {
        val normalized = TextAnalysisEngine.normalizeUnicodeWhitespace(text)
        if (normalized.isEmpty()) return false
        return DISTANCE_PATTERN.matcher(normalized).find()
    }

    fun isFareNode(text: String, viewId: String): Boolean {
        if (text.isEmpty()) return false
        if (TextAnalysisEngine.isTipBadgeNoise(text)) return false
        if (viewId.contains("fare") || viewId.contains("price") || viewId.contains("amount")) {
            return true
        }
        return matchesFareIndicator(text)
    }

    fun isPickupNode(text: String, viewId: String): Boolean {
        if (text.isEmpty()) return false
        val lower = text.lowercase(Locale.ROOT)
        if (lower.contains("drop") || lower.contains("destination")) return false
        if (viewId.contains("pickup_dist") || viewId.contains("pickup_distance")) return true
        return (lower.contains("pickup") || lower.contains("pick up") || lower.contains("pick-up") || lower.contains("away")) &&
                matchesDistancePattern(text)
    }

    fun isDropNode(text: String, viewId: String): Boolean {
        if (text.isEmpty()) return false
        val lower = text.lowercase(Locale.ROOT)
        if (viewId.contains("drop_dist") || viewId.contains("drop_distance")) return true
        return (lower.contains("drop") || lower.contains("drop off") || lower.contains("drop-off") || lower.contains("destination")) &&
                matchesDistancePattern(text)
    }

    fun isPickupLocationNode(text: String, viewId: String): Boolean {
        if (text.isEmpty() || TextAnalysisEngine.isTipBadgeNoise(text)) return false
        val lower = text.lowercase(Locale.ROOT)
        if (lower.contains("drop") || matchesDistancePattern(text) || matchesFareIndicator(text)) return false
        if (viewId.contains("pickup_loc") || viewId.contains("source_address") || viewId.contains("pickup_address")) return true
        return false
    }

    fun isDropLocationNode(text: String, viewId: String): Boolean {
        if (text.isEmpty() || TextAnalysisEngine.isTipBadgeNoise(text)) return false
        val lower = text.lowercase(Locale.ROOT)
        if (lower.contains("pickup") || matchesDistancePattern(text) || matchesFareIndicator(text)) return false
        if (viewId.contains("drop_loc") || viewId.contains("dest_address") || viewId.contains("drop_address")) return true
        return false
    }

    fun extractFareValue(fareText: String): Pair<Double?, List<Double>> {
        if (fareText.isEmpty() || TextAnalysisEngine.isTipBadgeNoise(fareText)) return null to emptyList()
        return TextAnalysisEngine.extractCurrencies(fareText)
    }

    fun extractDistanceValue(distanceText: String): Double? {
        val normalized = TextAnalysisEngine.normalizeUnicodeWhitespace(distanceText)
        if (normalized.isEmpty()) return null
        val matcher = DISTANCE_PATTERN.matcher(normalized)
        if (matcher.find()) {
            val numStr = matcher.group(1)?.replace(",", ".") ?: return null
            val unit = matcher.group(2)?.lowercase(Locale.ROOT) ?: "km"
            val rawNum = numStr.toDoubleOrNull() ?: return null
            return if (unit.startsWith("m") && !unit.startsWith("meter") && !unit.startsWith("km")) {
                rawNum / 1000.0
            } else if (unit.startsWith("meter")) {
                rawNum / 1000.0
            } else {
                rawNum
            }
        }
        return null
    }

    private fun cleanLocation(text: String): String {
        return TextAnalysisEngine.locationCleaner(text)
    }

    private fun isOversizedButtonContainer(bounds: Rect, cardBounds: Rect): Boolean {
        if (bounds.isEmpty) return false
        val density = try {
            Resources.getSystem().displayMetrics.density.takeIf { it > 0f } ?: 1.0f
        } catch (_: Exception) {
            1.0f
        }
        val maxBtnHeight = maxOf(400, (120f * density).toInt())
        if (bounds.height() > maxBtnHeight) return true
        if (!cardBounds.isEmpty) {
            if (bounds.height() > cardBounds.height() * 0.55f) return true
            val cardArea = cardBounds.width().toLong() * cardBounds.height()
            val nodeArea = bounds.width().toLong() * bounds.height()
            if (cardArea > 0 && nodeArea > (cardArea * 0.65)) return true
        }
        return false
    }

    private fun resolveClickableAcceptWithinCard(
        node: AccessibilityNodeInfo,
        cardBounds: Rect
    ): AccessibilityNodeInfo {
        val nodeBounds = Rect()
        node.getBoundsInScreen(nodeBounds)
        if (node.isClickable && node.isEnabled && !isOversizedButtonContainer(nodeBounds, cardBounds)) {
            @Suppress("DEPRECATION")
            return AccessibilityNodeInfo.obtain(node)
        }
        val clickableParent = findClickableParent(node, cardBounds)
        if (clickableParent != null) {
            val parentBounds = Rect()
            clickableParent.getBoundsInScreen(parentBounds)
            val parentFitsCard = cardBounds.isEmpty || parentBounds.isEmpty ||
                (parentBounds.top >= cardBounds.top - 12 &&
                    parentBounds.bottom <= cardBounds.bottom + 12 &&
                    parentBounds.left >= cardBounds.left - 12 &&
                    parentBounds.right <= cardBounds.right + 12)
            if (parentFitsCard && !isOversizedButtonContainer(parentBounds, cardBounds)) {
                return clickableParent
            }
            recycleNode(clickableParent)
        }
        @Suppress("DEPRECATION")
        return AccessibilityNodeInfo.obtain(node)
    }

    private fun matchesWordOrPhrase(text: String, keyword: String): Boolean {
        val kw = keyword.trim()
        if (kw.isEmpty()) return false
        if (text.equals(kw, ignoreCase = true)) return true
        val escaped = Regex.escape(kw)
        val pattern = if (kw.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == ' ' }) {
            Regex("""(?i)(?:^|[\s/|,•\-])$escaped(?:$|[\s/|,•\-!])""")
        } else {
            Regex("""(?i)$escaped""")
        }
        return pattern.containsMatchIn(text)
    }

    fun isRejectAction(content: String): Boolean {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return false
        if (RapidoAccessibilityService.REJECT_REGEX.containsMatchIn(trimmed)) return true
        return AppConfigRepository.effectiveRapidoRejectKeywords().any { kw ->
            matchesWordOrPhrase(trimmed, kw)
        }
    }

    fun isRapidoRejectId(viewId: String): Boolean {
        if (viewId.isBlank()) return false
        return RapidoAccessibilityService.RAPIDO_REJECT_ID_REGEX.containsMatchIn(viewId)
    }

    fun isAcceptAction(content: String): Boolean {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return false
        if (isRejectAction(trimmed)) return false
        if (RapidoAccessibilityService.CHAT_OR_NOTIFICATION_REGEX.containsMatchIn(trimmed)) return false
        if (RapidoAccessibilityService.ACCEPT_REGEX.containsMatchIn(trimmed)) return true
        return AppConfigRepository.effectiveRapidoAcceptKeywords().any { kw ->
            trimmed.equals(kw, ignoreCase = true)
        }
    }

    /**
     * Checks if [viewId] matches any remote `rapidoAcceptViewIds` entry (exact full ID or `:id/` suffix)
     * or built-in accept ID pattern, while strictly excluding reject IDs.
     */
    fun isRapidoAcceptId(viewId: String): Boolean {
        val trimmed = viewId.trim()
        if (trimmed.isEmpty()) return false
        if (isRapidoRejectId(trimmed)) return false
        val fullLower = trimmed.lowercase(Locale.ROOT)
        val suffixLower = fullLower.substringAfter(":id/", fullLower)
        val matchesConfigured = AppConfigRepository.effectiveRapidoAcceptViewIds().any { configured ->
            val cfgLower = configured.trim().lowercase(Locale.ROOT)
            val cfgSuffix = cfgLower.substringAfter(":id/", cfgLower)
            cfgLower.isNotEmpty() && (
                fullLower == cfgLower ||
                    suffixLower == cfgLower ||
                    suffixLower == cfgSuffix
                )
        }
        if (matchesConfigured) return true
        return RapidoAccessibilityService.RAPIDO_ACCEPT_ID_REGEX.containsMatchIn(trimmed)
    }

    private fun findAcceptNodeInSubtree(
        root: AccessibilityNodeInfo,
        screenWidthPx: Int = 0,
        excludeLeftSidebar: Boolean = true
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        @Suppress("DEPRECATION")
        queue.add(AccessibilityNodeInfo.obtain(root))

        val startTime = System.currentTimeMillis()
        val timeoutMs = 150L
        var textFallbackCandidate: AccessibilityNodeInfo? = null

        try {
            while (queue.isNotEmpty()) {
                if (System.currentTimeMillis() - startTime > timeoutMs) {
                    break
                }
                val node = queue.removeFirst()
                if (excludeLeftSidebar && screenWidthPx > 0) {
                    val b = Rect()
                    node.getBoundsInScreen(b)
                    if (isLeftSidebarNode(b, screenWidthPx)) {
                        recycleNode(node)
                        continue
                    }
                }
                val text = node.text?.toString() ?: ""
                val desc = node.contentDescription?.toString() ?: ""
                val viewId = node.viewIdResourceName ?: ""

                val isRejectNode = isRapidoRejectId(viewId) || isRejectAction(text) || isRejectAction(desc)
                if (!isRejectNode) {
                    // Priority 1: Authoritative viewIdResourceName match returns immediately
                    if (isRapidoAcceptId(viewId)) {
                        textFallbackCandidate?.let { recycleNode(it) }
                        textFallbackCandidate = null
                        return node
                    }
                    // Priority 2: Retain first text/desc match in case no viewId match exists in subtree
                    if (textFallbackCandidate == null && (isAcceptAction(text) || isAcceptAction(desc))) {
                        @Suppress("DEPRECATION")
                        textFallbackCandidate = AccessibilityNodeInfo.obtain(node)
                    }
                }

                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = node.getChild(i)
                    if (child != null) {
                        queue.add(child)
                    }
                }
                recycleNode(node)
            }
        } finally {
            while (queue.isNotEmpty()) {
                recycleNode(queue.removeFirst())
            }
        }
        return textFallbackCandidate
    }

    private fun containsFareInSubtree(
        root: AccessibilityNodeInfo,
        screenWidthPx: Int = 0,
        excludeLeftSidebar: Boolean = true
    ): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        @Suppress("DEPRECATION")
        queue.add(AccessibilityNodeInfo.obtain(root))

        val startTime = System.currentTimeMillis()
        val timeoutMs = 150L

        while (queue.isNotEmpty()) {
            if (System.currentTimeMillis() - startTime > timeoutMs) {
                while (queue.isNotEmpty()) {
                    recycleNode(queue.removeFirst())
                }
                break
            }
            val node = queue.removeFirst()
            if (excludeLeftSidebar && screenWidthPx > 0) {
                val b = Rect()
                node.getBoundsInScreen(b)
                if (isLeftSidebarNode(b, screenWidthPx)) {
                    recycleNode(node)
                    continue
                }
            }
            val text = node.text?.toString() ?: ""
            val desc = node.contentDescription?.toString() ?: ""
            val viewId = (node.viewIdResourceName ?: "").lowercase(Locale.ROOT)

            if (isFareNode(text, viewId) || isFareNode(desc, viewId)) {
                recycleNode(node)
                while (queue.isNotEmpty()) {
                    recycleNode(queue.removeFirst())
                }
                return true
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = node.getChild(i)
                if (child != null) {
                    queue.add(child)
                }
            }
            recycleNode(node)
        }
        return false
    }

    private fun containsDistanceInSubtree(
        root: AccessibilityNodeInfo,
        screenWidthPx: Int = 0,
        excludeLeftSidebar: Boolean = true
    ): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        @Suppress("DEPRECATION")
        queue.add(AccessibilityNodeInfo.obtain(root))

        val startTime = System.currentTimeMillis()
        val timeoutMs = 150L
        var sawStandaloneNumber = false
        var sawStandaloneDistanceUnit = false

        try {
            while (queue.isNotEmpty()) {
                if (System.currentTimeMillis() - startTime > timeoutMs) {
                    break
                }
                val node = queue.removeFirst()
                try {
                    if (excludeLeftSidebar && screenWidthPx > 0) {
                        val b = Rect()
                        node.getBoundsInScreen(b)
                        if (isLeftSidebarNode(b, screenWidthPx)) {
                            continue
                        }
                    }
                    val text = TextAnalysisEngine.normalizeUnicodeWhitespace(node.text?.toString() ?: "").trim()
                    val desc = TextAnalysisEngine.normalizeUnicodeWhitespace(node.contentDescription?.toString() ?: "").trim()
                    val viewId = (node.viewIdResourceName ?: "").lowercase(Locale.ROOT)

                    val hasDistText = (!TextAnalysisEngine.isTipBadgeNoise(text) && matchesDistancePattern(text)) ||
                        (!TextAnalysisEngine.isTipBadgeNoise(desc) && matchesDistancePattern(desc)) ||
                        viewId.contains("pickup_dist") ||
                        viewId.contains("pickup_distance") ||
                        viewId.contains("drop_dist") ||
                        viewId.contains("drop_distance")

                    if (hasDistText) {
                        return true
                    }

                    val effective = if (text.isNotEmpty()) text else desc
                    if (effective.isNotEmpty() && !TextAnalysisEngine.isTipBadgeNoise(effective)) {
                        if (STANDALONE_NUMBER_REGEX.matches(effective)) {
                            sawStandaloneNumber = true
                        } else if (STANDALONE_DISTANCE_UNIT_REGEX.matches(effective)) {
                            sawStandaloneDistanceUnit = true
                        }
                        if (sawStandaloneNumber && sawStandaloneDistanceUnit) {
                            return true
                        }
                    }

                    val childCount = node.childCount
                    for (i in 0 until childCount) {
                        val child = node.getChild(i)
                        if (child != null) {
                            queue.add(child)
                        }
                    }
                } finally {
                    recycleNode(node)
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                recycleNode(queue.removeFirst())
            }
        }
        return false
    }

    private fun findClickableParent(
        node: AccessibilityNodeInfo,
        cardBounds: Rect = Rect()
    ): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node.parent
        var depth = 0
        while (current != null && depth < 8) {
            if (!cardBounds.isEmpty) {
                val parentBounds = Rect()
                current.getBoundsInScreen(parentBounds)
                if (isOversizedButtonContainer(parentBounds, cardBounds)) {
                    recycleNode(current)
                    return null
                }
            }
            if (current.isClickable && current.isEnabled) {
                return current
            }
            val next = current.parent
            recycleNode(current)
            current = next
            depth++
        }
        current?.let { recycleNode(it) }
        return null
    }

    /**
     * Extracts structured pickup and drop locations from node texts based on relative positions
     * to the detected distance nodes, perfectly handling Rapido card structures like:
     * ["Auto Boost", "₹45", "₹ 57 AUTO", "0.6 km", "City Centre", "Premji's Park...", "2.4 km", "Rajkot railway station", "Rajkot Junction...", "Accept"]
     */
    fun extractStructuredLocations(nodeTexts: List<String>): Pair<String, String> {
        var pickupLoc = ""
        var dropLoc = ""

        val distIndices = mutableListOf<Int>()
        for (i in nodeTexts.indices) {
            val text = nodeTexts[i].trim()
            if (matchesDistancePattern(text) && !isFareNode(text, "")) {
                distIndices.add(i)
            }
        }

        if (distIndices.isNotEmpty()) {
            val pickupDistIdx = distIndices[0]
            val pickupParts = mutableListOf<String>()
            var i = pickupDistIdx + 1
            while (i < nodeTexts.size && (distIndices.size < 2 || i < distIndices[1])) {
                val t = nodeTexts[i].trim()
                if (isValidLocationText(t)) {
                    pickupParts.add(t)
                }
                i++
            }
            if (pickupParts.isNotEmpty()) {
                pickupLoc = pickupParts.joinToString(" • ")
            }
        }

        if (distIndices.size >= 2) {
            val dropDistIdx = distIndices[1]
            val dropParts = mutableListOf<String>()
            var i = dropDistIdx + 1
            while (i < nodeTexts.size) {
                val t = nodeTexts[i].trim()
                if (isAcceptAction(t) || isFareNode(t, "") || matchesDistancePattern(t)) {
                    break
                }
                if (isValidLocationText(t)) {
                    dropParts.add(t)
                }
                i++
            }
            if (dropParts.isNotEmpty()) {
                dropLoc = dropParts.joinToString(" • ")
            }
        }

        return pickupLoc to dropLoc
    }

    private fun isValidLocationText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length < 2) return false
        if (TextAnalysisEngine.isTipBadgeNoise(trimmed)) return false
        if (isSeeMoreOrdersText(trimmed)) return false
        if (isAcceptAction(trimmed)) return false
        if (matchesFareIndicator(trimmed)) return false
        if (matchesDistancePattern(trimmed)) return false
        val lower = trimmed.lowercase(Locale.ROOT)
        val noiseWords = setOf("accept", "decline", "reject", "order", "1 order", "go to", "auto boost", "auto", "bike", "orders")
        if (lower in noiseWords) return false
        return true
    }

    private fun recycleNode(node: AccessibilityNodeInfo?) {
        if (node == null) return
        val isRobolectricTest = BuildConfig.DEBUG && (
            android.os.Build.FINGERPRINT?.contains("robolectric", ignoreCase = true) == true ||
                runCatching { Class.forName("org.robolectric.Robolectric") }.isSuccess
        )
        if (isRobolectricTest || android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return
        }
        try {
            @Suppress("DEPRECATION")
            node.recycle()
        } catch (_: IllegalStateException) {
        }
    }
}
