package za.kilowatch.ultimatefilemanager.server

import org.w3c.dom.Element
import org.w3c.dom.Node
import za.kilowatch.ultimatefilemanager.server.DlnaSecurityFilter.EndpointType

/**
 * ContentDirectory:1 SOAP service handler for the DLNA Media Server.
 *
 * Dispatches incoming UPnP ContentDirectory actions (`Browse`, `Search`,
 * `GetSearchCapabilities`, `GetSortCapabilities`, `GetSystemUpdateID`)
 * against [DlnaMediaIndex] and returns well-formed SOAP 1.1 envelopes.
 */
object DlnaContentDirectory {

    private const val TAG = "DlnaContentDirectory"

    /** Maximum number of children returned in a single browse/search page. */
    private const val MAX_PAGE_SIZE = 200

    /** Maximum time (ms) a Browse/Search waits for an in-progress initial scan. */
    private const val SCAN_WAIT_TIMEOUT_MS = 5_000L

    data class SoapResult(
        val xml: String,
        val isFault: Boolean = false
    )

    // =========================================================================
    // Entry point
    // =========================================================================

    fun handleSoapAction(
        actionName: String,
        soapBody: Element,
        sourceIp: String,
        allowedRoots: List<String>,
        baseUrl: String = ""
    ): String = handleSoapActionWithStatus(actionName, soapBody, sourceIp, allowedRoots, baseUrl).xml

    fun handleSoapActionWithStatus(
        actionName: String,
        soapBody: Element,
        sourceIp: String,
        allowedRoots: List<String>,
        baseUrl: String = ""
    ): SoapResult {
        return when (actionName) {
            "Browse" -> handleBrowse(soapBody, sourceIp, allowedRoots, baseUrl)
            "Search" -> handleSearch(soapBody, sourceIp, allowedRoots, baseUrl)
            "GetSearchCapabilities" -> SoapResult(buildGetSearchCapabilitiesResponse())
            "GetSortCapabilities" -> SoapResult(buildGetSortCapabilitiesResponse())
            "GetSystemUpdateID" -> SoapResult(buildGetSystemUpdateIdResponse())
            else -> {
                DlnaLog.w(TAG, "Unsupported SOAP action: $actionName")
                SoapResult(buildSoapFault(401, "Invalid Action: $actionName"), isFault = true)
            }
        }
    }

    // =========================================================================
    // Browse dispatch
    // =========================================================================

    private fun handleBrowse(
        soapBody: Element,
        sourceIp: String,
        allowedRoots: List<String>,
        baseUrl: String = ""
    ): SoapResult {
        // 1. Rate-limit per source IP
        if (!DlnaSecurityFilter.allowRequest(sourceIp, EndpointType.HTTP_BROWSE)) {
            DlnaLog.w(TAG, "Rate limit exceeded for $sourceIp")
            return SoapResult(buildSoapFault(501, "Rate limit exceeded"), isFault = true)
        }

        // 2. Navigate: <s:Envelope> -> <s:Body> -> <u:Browse>
        val bodyElement = findChildElement(soapBody, "Body") ?: soapBody
        val browseElement = findChildElement(bodyElement, "Browse")
            ?: return SoapResult(buildSoapFault(402, "Malformed Browse request"), isFault = true)

        // 3. Extract standard Browse parameters
        val rawObjectId = extractStringParam(browseElement, "ObjectID", "0")
        val browseFlag = extractStringParam(browseElement, "BrowseFlag", "BrowseDirectChildren")
        val filter = extractStringParam(browseElement, "Filter", "*")
        val startingIndex = extractIntParam(browseElement, "StartingIndex", 0).coerceAtLeast(0)
        var requestedCount = extractIntParam(browseElement, "RequestedCount", 0)
        val sortCriteria = extractStringParam(browseElement, "SortCriteria", "")

        DlnaLog.d(TAG, "Browse: objectId=$rawObjectId flag=$browseFlag " +
            "startIndex=$startingIndex count=$requestedCount sort=$sortCriteria")

        // 4. Validate object ID against path traversal
        val objectId = validateObjectId(rawObjectId)
            ?: return SoapResult(buildSoapFault(701, "No such object"), isFault = true)

        // 5. Wait briefly if initial scan is still running
        DlnaMediaIndex.awaitScanIfRunning(SCAN_WAIT_TIMEOUT_MS)

        // 6. Cap requested count (0 means return all, capped at MAX_PAGE_SIZE)
        if (requestedCount <= 0 || requestedCount > MAX_PAGE_SIZE) {
            requestedCount = MAX_PAGE_SIZE
        }

        // 7. Dispatch by BrowseFlag
        return when (browseFlag) {
            "BrowseMetadata" -> handleBrowseMetadata(objectId, filter, allowedRoots, baseUrl)
            "BrowseDirectChildren" -> handleBrowseDirectChildren(
                objectId, startingIndex, requestedCount, filter, allowedRoots, baseUrl
            )
            else -> SoapResult(buildSoapFault(402, "Unsupported BrowseFlag: $browseFlag"), isFault = true)
        }
    }

    // =========================================================================
    // Search dispatch
    // =========================================================================

    private fun handleSearch(
        soapBody: Element,
        sourceIp: String,
        allowedRoots: List<String>,
        baseUrl: String = ""
    ): SoapResult {
        if (!DlnaSecurityFilter.allowRequest(sourceIp, EndpointType.HTTP_BROWSE)) {
            DlnaLog.w(TAG, "Rate limit exceeded for $sourceIp")
            return SoapResult(buildSoapFault(501, "Rate limit exceeded"), isFault = true)
        }

        val bodyElement = findChildElement(soapBody, "Body") ?: soapBody
        val searchElement = findChildElement(bodyElement, "Search")
            ?: return SoapResult(buildSoapFault(402, "Malformed Search request"), isFault = true)

        val rawContainerId = extractStringParam(searchElement, "ContainerID", "0")
        val searchCriteria = extractStringParam(searchElement, "SearchCriteria", "*")
        val filter = extractStringParam(searchElement, "Filter", "*")
        val startingIndex = extractIntParam(searchElement, "StartingIndex", 0).coerceAtLeast(0)
        var requestedCount = extractIntParam(searchElement, "RequestedCount", 0)

        DlnaLog.d(TAG, "Search: containerId=$rawContainerId criteria=$searchCriteria " +
            "startIndex=$startingIndex count=$requestedCount")

        val containerId = validateObjectId(rawContainerId)
            ?: return SoapResult(buildSoapFault(710, "No such container"), isFault = true)

        DlnaMediaIndex.awaitScanIfRunning(SCAN_WAIT_TIMEOUT_MS)

        val container = DlnaMediaIndex.getItem(containerId)
        if (container == null || !container.isContainer) {
            return SoapResult(buildSoapFault(710, "No such container"), isFault = true)
        }

        if (requestedCount <= 0 || requestedCount > MAX_PAGE_SIZE) {
            requestedCount = MAX_PAGE_SIZE
        }

        val (allMatched, _) = DlnaMediaIndex.search(
            containerId = containerId,
            searchCriteria = searchCriteria,
            startIndex = 0,
            count = Int.MAX_VALUE
        )

        val preparedRoots = DlnaSecurityFilter.prepareAllowedRoots(allowedRoots)
        val validatedAll = validateAndRewriteItems(allMatched, preparedRoots, baseUrl)
        val page = validatedAll.drop(startingIndex).take(requestedCount)
        val didlLite = DlnaXmlParser.buildDidlLite(page, filter)
        return SoapResult(buildSearchResponse(didlLite, page.size, validatedAll.size))
    }

    // =========================================================================
    // BrowseMetadata — single container / item
    // =========================================================================

    private fun handleBrowseMetadata(
        objectId: String,
        filter: String,
        allowedRoots: List<String>,
        baseUrl: String = ""
    ): SoapResult {
        val item = DlnaMediaIndex.getItem(objectId)

        if (item == null) {
            DlnaLog.d(TAG, "Metadata requested for unknown object: $objectId")
            return SoapResult(buildSoapFault(701, "No such object"), isFault = true)
        }

        val preparedRoots = DlnaSecurityFilter.prepareAllowedRoots(allowedRoots)
        val itemsToReturn = validateAndRewriteItems(listOf(item), preparedRoots, baseUrl)
        if (itemsToReturn.isEmpty()) {
            return SoapResult(buildSoapFault(701, "No such object"), isFault = true)
        }
        val didlLite = DlnaXmlParser.buildDidlLite(itemsToReturn, filter)
        return SoapResult(buildBrowseResponse(didlLite, itemsToReturn.size, itemsToReturn.size))
    }

    // =========================================================================
    // BrowseDirectChildren — paginated child listing
    // =========================================================================

    private fun handleBrowseDirectChildren(
        objectId: String,
        startingIndex: Int,
        requestedCount: Int,
        filter: String,
        allowedRoots: List<String>,
        baseUrl: String = ""
    ): SoapResult {
        val container = DlnaMediaIndex.getItem(objectId)
            ?: return SoapResult(buildSoapFault(701, "No such object"), isFault = true)
        if (!container.isContainer) {
            return SoapResult(buildSoapFault(701, "No such object"), isFault = true)
        }

        val children = DlnaMediaIndex.getChildren(objectId, startingIndex, requestedCount)
        val totalMatches = DlnaMediaIndex.getTotalMatches(objectId)

        val preparedRoots = DlnaSecurityFilter.prepareAllowedRoots(allowedRoots)
        val validatedChildren = validateAndRewriteItems(children, preparedRoots, baseUrl)
        val effectiveTotal = if (startingIndex == 0 && children.size == totalMatches) {
            validatedChildren.size
        } else {
            totalMatches
        }

        val didlLite = DlnaXmlParser.buildDidlLite(validatedChildren, filter)
        DlnaLog.d(TAG, "BrowseDirectChildren: returned ${validatedChildren.size}/$effectiveTotal " +
            "items for container $objectId")
        return SoapResult(buildBrowseResponse(didlLite, validatedChildren.size, effectiveTotal))
    }

    private fun validateAndRewriteItems(
        items: List<MediaItem>,
        preparedRoots: DlnaSecurityFilter.PreparedAllowedRoots,
        baseUrl: String
    ): List<MediaItem> {
        val mediaBaseUrl = baseUrl.trimEnd('/')
        return items.filter { item ->
            if (item.uri.isNotBlank()) {
                val valid = DlnaSecurityFilter.validatePath(item.uri, preparedRoots) != null
                if (!valid) {
                    DlnaLog.w(TAG, "Filtering out item ${item.id} with invalid path")
                }
                valid
            } else {
                true
            }
        }.map { item ->
            if (!item.isContainer && item.uri.isNotBlank() && mediaBaseUrl.isNotEmpty()) {
                item.copy(uri = "$mediaBaseUrl/media/${item.id}")
            } else {
                item
            }
        }
    }

    // =========================================================================
    // SOAP response builders
    // =========================================================================

    private fun buildBrowseResponse(
        didlLite: String,
        numberReturned: Int,
        totalMatches: Int
    ): String {
        val escapedResult = DlnaXmlParser.encodeXmlText(didlLite)
        val updateId = DlnaMediaIndex.systemUpdateId
        return """<?xml version="1.0" encoding="UTF-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:BrowseResponse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1">
      <Result>$escapedResult</Result>
      <NumberReturned>$numberReturned</NumberReturned>
      <TotalMatches>$totalMatches</TotalMatches>
      <UpdateID>$updateId</UpdateID>
    </u:BrowseResponse>
  </s:Body>
</s:Envelope>"""
    }

    private fun buildSearchResponse(
        didlLite: String,
        numberReturned: Int,
        totalMatches: Int
    ): String {
        val escapedResult = DlnaXmlParser.encodeXmlText(didlLite)
        val updateId = DlnaMediaIndex.systemUpdateId
        return """<?xml version="1.0" encoding="UTF-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:SearchResponse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1">
      <Result>$escapedResult</Result>
      <NumberReturned>$numberReturned</NumberReturned>
      <TotalMatches>$totalMatches</TotalMatches>
      <UpdateID>$updateId</UpdateID>
    </u:SearchResponse>
  </s:Body>
</s:Envelope>"""
    }

    private fun buildGetSearchCapabilitiesResponse(): String {
        return """<?xml version="1.0" encoding="UTF-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:GetSearchCapabilitiesResponse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1">
      <SearchCaps>dc:title,upnp:class</SearchCaps>
    </u:GetSearchCapabilitiesResponse>
  </s:Body>
</s:Envelope>"""
    }

    private fun buildGetSortCapabilitiesResponse(): String {
        return """<?xml version="1.0" encoding="UTF-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:GetSortCapabilitiesResponse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1">
      <SortCaps></SortCaps>
    </u:GetSortCapabilitiesResponse>
  </s:Body>
</s:Envelope>"""
    }

    private fun buildGetSystemUpdateIdResponse(): String {
        val updateId = DlnaMediaIndex.systemUpdateId
        return """<?xml version="1.0" encoding="UTF-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:GetSystemUpdateIDResponse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1">
      <Id>$updateId</Id>
    </u:GetSystemUpdateIDResponse>
  </s:Body>
</s:Envelope>"""
    }

    private fun buildSoapFault(errorCode: Int, message: String): String {
        val safeMessage = DlnaXmlParser.encodeXmlText(message)
        return """<?xml version="1.0" encoding="UTF-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <s:Fault>
      <faultcode>s:Client</faultcode>
      <faultstring>UPnPError</faultstring>
      <detail>
        <UPnPError xmlns="urn:schemas-upnp-org:control-1-0">
          <errorCode>$errorCode</errorCode>
          <errorDescription>$safeMessage</errorDescription>
        </UPnPError>
      </detail>
    </s:Fault>
  </s:Body>
</s:Envelope>"""
    }

    // =========================================================================
    // Parameter extraction helpers
    // =========================================================================

    /**
     * Extract a string parameter from the child elements of [parent].
     *
     * @param parent       The parent element (e.g. `<u:Browse>`).
     * @param paramName    The child element name to find.
     * @param defaultValue Value returned when the child element is absent.
     */
    private fun extractStringParam(
        parent: Element,
        paramName: String,
        defaultValue: String
    ): String {
        val child = findChildElement(parent, paramName)
        val value = child?.textContent?.trim()
        return if (value != null) value else defaultValue
    }

    /**
     * Extract an integer parameter from the child elements of [parent].
     *
     * @param parent       The parent element (e.g. `<u:Browse>`).
     * @param paramName    The child element name to find.
     * @param defaultValue Value returned when the child element is absent or
     *                     its text content is not a valid integer.
     */
    private fun extractIntParam(
        parent: Element,
        paramName: String,
        defaultValue: Int
    ): Int {
        val child = findChildElement(parent, paramName)
        if (child == null) return defaultValue
        return child.textContent?.trim()?.toIntOrNull() ?: defaultValue
    }

    // =========================================================================
    // DOM navigation helpers
    // =========================================================================

    /**
     * Find the first child [Element] of [parent] whose local name or tag name
     * matches [childName].
     */
    private fun findChildElement(parent: Element, childName: String): Element? {
        var child = parent.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) {
                val el = child as Element
                if (elementNameMatches(el, childName)) return el
            }
            child = child.nextSibling
        }
        return null
    }

    /**
     * Returns `true` if [element]'s local name or tag name equals [name].
     *
     * Covers three cases:
     * 1. Namespace-aware: `localName == "Browse"`
     * 2. No prefix: `tagName == "Browse"`
     * 3. With prefix: `tagName == "u:Browse"` (matches via `endsWith`)
     */
    private fun elementNameMatches(element: Element, name: String): Boolean {
        val localName = element.localName
        if (localName == name) return true
        val tagName = element.tagName
        return tagName == name || tagName.endsWith(":$name")
    }

    // =========================================================================
    // Input validation
    // =========================================================================

    /**
     * Validate an object ID against path traversal attacks.
     *
     * Rejects IDs containing:
     * - `..` (parent directory traversal)
     * - `/` or `\` (path separators)
     * - Null bytes (0x00)
     *
     * @return The trimmed object ID if valid, `null` if the ID is empty or
     *         contains traversal characters.
     */
    private fun validateObjectId(id: String): String? {
        if (id.isBlank()) return null
        if (id.contains('\u0000') || id.contains("..") || id.contains("/") || id.contains("\\")) {
            DlnaLog.w(TAG, "Object ID rejected (contains traversal chars): $id")
            return null
        }
        return id.trim()
    }
}
