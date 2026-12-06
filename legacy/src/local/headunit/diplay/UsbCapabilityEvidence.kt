package local.headunit.diplay

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

/** One authorized iPhone connection's descriptors, controller observations and outcomes. */
internal class UsbCapabilityEvidence(private val context: Context, private val connection: String) {
    companion object {
        private const val CHUNK_BYTES = 192
        private const val CAPTURE_BYTES = 3072

        fun enabled(): Boolean = Build.VERSION.SDK_INT == 17 &&
            "haoke".equals(Build.MANUFACTURER?.trim(), true) &&
            "ac822x".equals(Build.MODEL?.trim(), true) &&
            "ac8317".equals(Build.DEVICE?.trim(), true) &&
            "autochipsac83xx".equals(Build.HARDWARE?.trim(), true)
    }

    private val captureKeys = HashSet<String>()
    private var remaining = CAPTURE_BYTES
    private var limitReported = false
    private val firstDescriptorPhase = HashMap<String, String>()

    fun record(phase: String, summary: String) {
        try {
            MainActivity.record(context, "USB_CAPABILITIES", JSONObject()
                .put("connection", connection).put("phase", phase)
                .put("diagnosticSummary", "connection=$connection phase=$phase $summary"))
        } catch (_: Exception) {
            // Diagnostic collection cannot interrupt projection.
        }
    }

    fun controllerInventory() {
        val gadgetFunctions = observedValue(File(ANDROID_GADGET, "functions"))
        record("host_start",
            "hostFeature=${context.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)} " +
                "kernel=${token(System.getProperty("os.version").orEmpty())} " +
                "gadgetState=${observedValue(File(ANDROID_GADGET, "state"))} " +
                "gadgetEnabled=${observedValue(File(ANDROID_GADGET, "enable"))} " +
                "gadgetFunctions=$gadgetFunctions " +
                "globalRoleEntries=${directoryStatus(USB_ROLE_CLASS)} globalUdcEntries=${directoryStatus(UDC_CLASS)}")

        val functionFs = children(FUNCTION_FS)
        val legacyFunctions = children(ANDROID_GADGET)
        val modules = listOf("usb_f_ncm", "usb_f_fs", "usb_f_iap2")
            .joinToString(",") { "$it:${fileVisibility(File("/sys/module", it))}" }
        record("gadget_inventory",
            "legacyGadget=${directoryStatus(ANDROID_GADGET, legacyFunctions)} " +
                "legacyFunctionHints=${functionHints(legacyFunctions?.map { it.name })} " +
                "dualRoleEntries=${directoryStatus(DUAL_ROLE_CLASS)} typecEntries=${directoryStatus(TYPE_C_CLASS)} " +
                "functionFs=${directoryStatus(FUNCTION_FS, functionFs)} " +
                "functionFsHints=${functionHints(functionFs?.map { "ffs.${it.name}" })} " +
                "moduleVisibility=$modules suPathVisibility=${suVisibility()}")
        record("configfs_inventory",
            "configUsbGadget=${configfsStatus(CONFIG_GADGET)} sysConfigUsbGadget=${configfsStatus(SYS_CONFIG_GADGET)}")
    }

    fun deviceSnapshot(phase: String, device: UsbDevice?, appPermission: Boolean) {
        if (device == null) {
            record(phase, "frameworkDevice=not_observed")
            return
        }
        val address = DEVICE_ADDRESS.matchEntire(device.deviceName)
        val bus = address?.groupValues?.get(1)?.toIntOrNull()
        val number = address?.groupValues?.get(2)?.toIntOrNull()
        val identity = "vid=${device.vendorId.toString(16)} pid=${device.productId.toString(16)} " +
            "frameworkInterfaces=${device.interfaceCount} appPermission=$appPermission"
        if (bus == null || number == null) {
            record(phase, "$identity kernelMatch=address_unavailable")
            return
        }
        val nodes = File("/sys/bus/usb/devices").listFiles()
        val matches = nodes?.asSequence()?.take(128)?.filter {
            USB_NODE.matches(it.name) && matchesDevice(it, bus, number, device)
        }?.take(2)?.toList()
        val node = matches?.singleOrNull()
        if (node == null) {
            val status = when {
                matches == null -> "directory_unreadable"
                matches.size > 1 -> "ambiguous"
                else -> "not_observed"
            }
            record(phase, "$identity bus=$bus address=$number kernelMatch=$status")
            return
        }

        val active = read(node, "bConfigurationValue")
        val driverOwners = nodes!!.asSequence()
            .filter { active.toIntOrNull() != null && it.name.startsWith("${node.name}:$active.") }
            .take(16).map { "${it.name.substringAfter(':')}:${driver(it)}" }.joinToString(",").ifEmpty { "unknown" }
        val rootBus = resolvedSysfs(File("/sys/bus/usb/devices/usb$bus"))
        val peerPath = resolvedSysfs(node)
        val controller = if (rootBus != null && peerPath != null &&
            peerPath.path.startsWith(rootBus.path + "/")) rootBus.parentFile else null
        val role = controller?.let {
            "controller=${token(it.name)} hostDriver=${driver(it)} " +
                "controllerRole=${observedValue(File(it, "mode"))} " +
                "configuredRole=${observedValue(File(File(it, "of_node"), "dr_mode"))}"
        } ?: "controller=unknown controllerAssociation=unavailable"
        val summary = "$identity bus=$bus address=$number port=${token(node.name)} kernelMatch=verified " +
            "sysfsActive=$active offered=${read(node, "bNumConfigurations")} speed=${read(node, "speed")} " +
            "usbVersion=${read(node, "version")} kernelAuthorized=${read(node, "authorized")} $role"
        if (!matchesDevice(node, bus, number, device)) {
            record(phase, "$identity bus=$bus address=$number kernelMatch=stale")
            return
        }
        if (read(node, "bConfigurationValue") != active) {
            record(phase, "$identity bus=$bus address=$number kernelMatch=configuration_changed")
            return
        }
        record(phase, summary)
        record("interface_drivers", "observation=$phase bus=$bus address=$number owners=${driverOwners.take(430)}")
        if (controller != null) {
            record("peer_controller_role",
                "observation=$phase bus=$bus address=$number controller=${token(controller.name)} " +
                    "association=verified_usb_bus_parent " +
                    "linkedLegacyGadget=${controllerRelation(ANDROID_GADGET, controller)} " +
                    "linkedUdc=${controllerClassStatus(UDC_CLASS, controller, "state")} " +
                    "linkedRoleSwitch=${controllerClassStatus(USB_ROLE_CLASS, controller, "role")} " +
                    "linkedDualRole=${controllerClassStatus(DUAL_ROLE_CLASS, controller, "data_role")} " +
                    "linkedTypeC=${controllerClassStatus(TYPE_C_CLASS, controller, "data_role")}")
        }
    }

    /** Receives the original successful descriptor reads. It never sends USB traffic. */
    fun descriptors(phase: String, enumeration: String): (Int, ByteArray) -> Unit = observation@{ value, raw ->
        try {
            val isDevice = value ushr 8 == 1
            val config = if (!isDevice) raw[5].toInt() and 255 else 0
            val (payload, redacted) = try {
                filterDescriptor(raw, isDevice)
            } catch (_: IllegalArgumentException) {
                record(phase, "enumeration=$enumeration request=${value.toString(16)} config=$config total=${raw.size} descriptorCapture=malformed_header_only")
                raw.copyOf(minOf(raw.size, 9)) to 0
            }
            val hash = hex(MessageDigest.getInstance("SHA-256").digest(payload))
            val descriptorKey = "$enumeration:$value:$hash"
            val previousPhase = firstDescriptorPhase[descriptorKey]
            if (captureKeys.add("$phase:$descriptorKey")) {
                if (previousPhase != null) {
                    record(phase, "enumeration=$enumeration request=${value.toString(16)} config=$config unchangedFrom=$previousPhase sha256=$hash")
                    return@observation
                }
                val limit = minOf(remaining, payload.size)
                if (limit == raw.size) firstDescriptorPhase[descriptorKey] = phase
                var offset = 0
                while (offset < limit) {
                    val end = minOf(offset + CHUNK_BYTES, limit)
                    record(phase, "enumeration=$enumeration request=${value.toString(16)} config=$config total=${raw.size} " +
                        "collected=$limit redactions=$redacted sha256=$hash offset=$offset bytes=${hex(payload, offset, end)}")
                    offset = end
                }
                remaining -= limit
                if (limit != payload.size && !limitReported) {
                    record(phase, "descriptorCapture=limited maxBytes=$CAPTURE_BYTES")
                    limitReported = true
                }
            }
        } catch (_: Exception) {
            record(phase, "descriptorCapture=unavailable")
        }
    }

    private fun matchesDevice(node: File, bus: Int, address: Int, device: UsbDevice): Boolean =
        read(node, "busnum").toIntOrNull() == bus && read(node, "devnum").toIntOrNull() == address &&
            read(node, "idVendor").toIntOrNull(16) == device.vendorId &&
            read(node, "idProduct").toIntOrNull(16) == device.productId

    private fun driver(path: File): String = try {
        val link = File(path, "driver")
        val resolved = link.canonicalFile
        if (resolved.name == "driver") "unknown" else token(resolved.name)
    } catch (_: Exception) {
        "unknown"
    }

    private fun resolvedSysfs(path: File): File? = try {
        path.canonicalFile.takeIf { it.path.startsWith("/sys/devices/") && it.exists() }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private fun controllerRelation(node: File, controller: File): String {
        val resolved = listOfNotNull(resolvedSysfs(node), resolvedSysfs(File(node, "device")))
        return when {
            resolved.any { it == controller || it.path.startsWith(controller.path + "/") } -> "associated"
            resolved.isNotEmpty() -> "unmapped"
            else -> "unknown"
        }
    }

    private fun controllerClassStatus(root: File, controller: File, attribute: String): String {
        val entries = children(root) ?: return directoryStatus(root, null)
        if (entries.isEmpty()) return "empty"
        val associated = entries.take(MAX_INVENTORY_ENTRIES)
            .filter { controllerRelation(it, controller) == "associated" }
        if (associated.isEmpty()) return "not_associated_in_sample"
        return "associated:${associated.take(2).joinToString(",") { observedValue(File(it, attribute)) }}"
    }

    private fun configfsStatus(root: File): String {
        val gadgets = children(root) ?: return directoryStatus(root, null)
        if (gadgets.isEmpty()) return "empty"
        val hints = mutableSetOf<String>()
        val boundHints = mutableSetOf<String>()
        var functionsReadable = false
        var linksReadable = false
        var bound = 0
        var unobserved = 0
        for (gadget in gadgets.take(MAX_INVENTORY_ENTRIES)) {
            val functions = children(File(gadget, "functions"))
            if (functions != null) {
                functionsReadable = true
                hints.addAll(recognizedFunctions(functions.map { it.name }))
            }
            when (observedValue(File(gadget, "UDC"))) {
                "unknown", "unreadable", "absent" -> unobserved++
                "empty", "none" -> Unit
                else -> {
                    bound++
                    val configurations = children(File(gadget, "configs")) ?: continue
                    for (configuration in configurations.take(MAX_INVENTORY_ENTRIES)) {
                        val links = children(configuration) ?: continue
                        linksReadable = true
                        boundHints.addAll(recognizedFunctions(links.map { it.name }))
                    }
                }
            }
        }
        return "visible:${gadgets.size},examined:${minOf(gadgets.size, MAX_INVENTORY_ENTRIES)}," +
            "bound:$bound,bindingUnknown:$unobserved,functions:${formatHints(hints, functionsReadable)}," +
            "boundConfigLinks:${formatHints(boundHints, linksReadable)}"
    }

    private fun functionHints(names: List<String>?): String =
        formatHints(recognizedFunctions(names.orEmpty()), names != null)

    private fun formatHints(hints: Set<String>, observed: Boolean): String =
        if (!observed) "unknown" else hints.sorted().joinToString(",").ifEmpty { "not_observed" }

    private fun recognizedFunctions(names: List<String>): Set<String> {
        val hints = mutableSetOf<String>()
        for (name in names) {
            val function = name.lowercase(Locale.ROOT)
            if (function == "iap2" || function == "f_iap2" || function.startsWith("iap2.") || function == "ffs.iap2") hints.add("iap2")
            if (function == "ncm" || function == "f_ncm" || function.startsWith("ncm.")) hints.add("ncm")
            if (function == "ffs" || function == "f_ffs" || function.startsWith("ffs.")) hints.add("functionfs")
        }
        return hints
    }

    private fun suVisibility(): String {
        val paths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/vendor/bin/su")
        var uncertain = false
        var visible = false
        for (name in paths) {
            val path = File(name)
            if (runCatching { path.isFile && path.canExecute() }.getOrDefault(false)) return "executable_observed"
            when (fileVisibility(path)) {
                "present", "unreadable" -> visible = true
                "unknown" -> uncertain = true
            }
        }
        return if (visible) "visible_execution_unverified" else if (uncertain) "unknown" else "absent_in_checked_paths"
    }

    private fun observedValue(path: File): String = try {
        FileInputStream(path).use { stream ->
            val bytes = ByteArray(256)
            val count = stream.read(bytes)
            if (count <= 0) "empty" else {
                val value = String(bytes, 0, count, Charsets.US_ASCII).trim()
                if (value.isEmpty()) "empty" else token(value)
            }
        }
    } catch (_: IOException) {
        fileVisibility(path).let { if (it == "present") "unreadable" else it }
    } catch (_: SecurityException) {
        "unreadable"
    }

    private fun children(path: File): List<File>? = runCatching { path.listFiles()?.sortedBy { it.name } }.getOrNull()

    private fun directoryStatus(path: File, entries: List<File>? = children(path)): String =
        entries?.let { if (it.isEmpty()) "empty" else "visible:${it.size}" }
            ?: fileVisibility(path).let { if (it == "present") "unreadable" else it }

    private fun fileVisibility(path: File): String = runCatching {
        if (path.exists()) return@runCatching "present"
        val siblings = path.parentFile?.list() ?: return@runCatching "unknown"
        if (path.name in siblings) "unreadable" else "absent"
    }.getOrDefault("unreadable")

    private fun read(path: File, name: String): String = token(UsbPresenceLog.read(File(path, name)))

    private fun token(value: String): String =
        value.filter { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' || it in "._,:-" }
            .take(48).ifEmpty { "unknown" }
}

/** Retain standard topology and CDC functional descriptors. Zero opaque vendor payloads. */
internal fun filterDescriptor(raw: ByteArray, isDevice: Boolean): Pair<ByteArray, Int> {
    if (isDevice) return raw to 0
    val output = raw.copyOf()
    var offset = 0
    var interfaceClass = -1
    var redacted = 0
    while (offset + 1 < output.size) {
        val size = raw[offset].toInt() and 255
        val type = raw[offset + 1].toInt() and 255
        require(size >= 2 && offset + size <= output.size)
        if (type == 4 && size >= 9) interfaceClass = raw[offset + 5].toInt() and 255
        val standard = type == 2 || type == 4 || type == 5 || type == 11 || type == 0x30
        val cdcFunctional = (type == 0x24 || type == 0x25) && (interfaceClass == 2 || interfaceClass == 10)
        if (!standard && !cdcFunctional && size > 2) {
            java.util.Arrays.fill(output, offset + 2, offset + size, 0.toByte())
            redacted++
        }
        offset += size
    }
    require(offset == output.size)
    return output to redacted
}

private val DEVICE_ADDRESS = Regex("/dev/bus/usb/([0-9]{1,3})/([0-9]{1,3})")
private val USB_NODE = Regex("[0-9]+-[0-9.]+")
private const val MAX_INVENTORY_ENTRIES = 8
private val ANDROID_GADGET = File("/sys/class/android_usb/android0")
private val CONFIG_GADGET = File("/config/usb_gadget")
private val SYS_CONFIG_GADGET = File("/sys/kernel/config/usb_gadget")
private val USB_ROLE_CLASS = File("/sys/class/usb_role")
private val DUAL_ROLE_CLASS = File("/sys/class/dual_role_usb")
private val TYPE_C_CLASS = File("/sys/class/typec")
private val UDC_CLASS = File("/sys/class/udc")
private val FUNCTION_FS = File("/dev/usb-ffs")
private val HEX = "0123456789abcdef"
private fun hex(bytes: ByteArray, start: Int = 0, end: Int = bytes.size): String =
    String(CharArray((end - start) * 2).also { text ->
        for (i in start until end) {
            val value = bytes[i].toInt() and 255
            val at = (i - start) * 2
            text[at] = HEX[value ushr 4]
            text[at + 1] = HEX[value and 15]
        }
    })
