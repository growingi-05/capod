package eu.darken.capod.casefinder.ui

import android.content.Context
import android.os.Build
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.casefinder.core.BatteryReading
import eu.darken.capod.casefinder.core.BroadcastCensus
import eu.darken.capod.casefinder.core.CaseFinderScanner
import eu.darken.capod.casefinder.core.CaseFinderScanner.Sighting
import eu.darken.capod.casefinder.core.CaseFinderScanner.Target
import eu.darken.capod.casefinder.core.CaseKey
import eu.darken.capod.casefinder.core.CaseSoundProbe
import eu.darken.capod.casefinder.core.FindMyBeacon
import eu.darken.capod.common.BuildConfigWrap
import eu.darken.capod.common.ClipboardHelper
import eu.darken.capod.common.TimeSource
import eu.darken.capod.common.bluetooth.redactedForLogs
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.asLog
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.flow.SingleEventFlow
import eu.darken.capod.common.permissions.Permission
import eu.darken.capod.common.permissions.isRequired
import eu.darken.capod.common.uix.ViewModel4
import eu.darken.capod.main.core.GeneralSettings
import eu.darken.capod.profiles.core.AppleDeviceProfile
import eu.darken.capod.profiles.core.DeviceProfilesRepo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject

@HiltViewModel
class CaseFinderViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    dispatcherProvider: DispatcherProvider,
    profilesRepo: DeviceProfilesRepo,
    generalSettings: GeneralSettings,
    private val scanner: CaseFinderScanner,
    private val soundProbe: CaseSoundProbe,
    private val clipboardHelper: ClipboardHelper,
    private val timeSource: TimeSource,
) : ViewModel4(dispatcherProvider) {

    sealed interface Event {
        data object LogCopied : Event
    }

    val events = SingleEventFlow<Event>()

    sealed interface Probe {
        data object Idle : Probe
        data class Running(val targetId: String, val phase: CaseSoundProbe.Phase) : Probe
        data class Done(val targetId: String, val outcome: CaseSoundProbe.Outcome) : Probe
    }

    sealed interface ScanProblem {
        data object MissingPermission : ScanProblem
        data class Failed(val message: String?) : ScanProblem
    }

    data class Item(
        val id: String,
        val kind: Kind,
        /** Profile name for [Kind.OWN_CASE], shortened address for everything else. */
        val label: String,
        val rssi: Int,
        val ageSeconds: Long,
        val isConnectable: Boolean,
        val caseBattery: BatteryReading?,
        /** False for an accessory that is with its owner: it refuses strangers by design. */
        val canRing: Boolean,
    ) {
        enum class Kind { OWN_CASE, NEARBY_CASE, FIND_MY_AIRPODS, FIND_MY_ACCESSORY }
    }

    data class State(
        val hasProfileKey: Boolean = false,
        val scanProblem: ScanProblem? = null,
        val items: List<Item> = emptyList(),
        /** Case broadcasts nearby that none of the profile keys decrypts. */
        val foreignCaseCount: Int = 0,
        val probe: Probe = Probe.Idle,
        val log: List<String> = emptyList(),
    )

    private data class Tracked(val id: String, val sighting: Sighting, val hits: Int)

    private data class Nearby(val items: List<Item>, val foreignCaseCount: Int)

    private class ScanRequest(val keys: List<CaseKey>, val useFilter: Boolean)

    private val probe = MutableStateFlow<Probe>(Probe.Idle)
    private val logLines = MutableStateFlow<List<String>>(emptyList())
    private val scanProblem = MutableStateFlow<ScanProblem?>(null)
    private val rescanRequests = MutableStateFlow(0)
    private var probeJob: Job? = null
    private val census = BroadcastCensus()

    @Volatile private var tracked: Map<String, Tracked> = emptyMap()
    @Volatile private var reportKeyCount = 0

    private val caseKeys: Flow<List<CaseKey>> = profilesRepo.profiles
        .map { profiles ->
            profiles.filterIsInstance<AppleDeviceProfile>().mapNotNull { profile ->
                profile.encryptionKey?.let { CaseKey(profileId = profile.id, label = profile.label, key = it) }
            }
        }
        .distinctUntilChanged { old, new ->
            old.size == new.size && old.zip(new).all { (a, b) ->
                a.profileId == b.profileId && a.label == b.label && a.key.contentEquals(b.key)
            }
        }

    // Scanning is paused while a probe runs: connecting is unreliable during a low latency scan.
    private val sightings: Flow<Map<String, Tracked>> = combine(
        caseKeys,
        generalSettings.isOffloadedFilteringDisabled.flow,
        probe.map { it is Probe.Running }.distinctUntilChanged(),
        rescanRequests,
    ) { keys, filteringDisabled, probing, _ ->
        ScanRequest(keys, useFilter = !filteringDisabled).takeUnless { probing }
    }
        .flatMapLatest { request ->
            when {
                request == null -> emptyFlow<Sighting>()
                missesPermission() -> {
                    scanProblem.value = ScanProblem.MissingPermission
                    emptyFlow<Sighting>()
                }

                else -> {
                    scanProblem.value = null
                    scanner.scan(request.keys, census, request.useFilter).catch { e ->
                        log(TAG, WARN) { "Case scan failed: ${e.asLog()}" }
                        scanProblem.value = ScanProblem.Failed(e.message)
                    }
                }
            }
        }
        .runningFold(emptyMap<String, Tracked>()) { known, sighting -> known.updatedWith(sighting) }
        .onEach { tracked = it }
        .sample(UI_SAMPLE_MS)
        .onStart { emit(emptyMap()) }

    private val ticker: Flow<Long> = flow {
        while (true) {
            emit(timeSource.elapsedRealtime())
            delay(TICK_MS)
        }
    }

    private val nearby: Flow<Nearby> = combine(sightings, ticker) { known, now ->
        Nearby(
            items = known.values
                .mapNotNull { it.toItem(now) }
                .sortedWith(compareBy<Item> { it.kind != Item.Kind.OWN_CASE }.thenByDescending { it.rssi }),
            foreignCaseCount = known.values.count {
                it.sighting.target is Target.ForeignCase && now - it.sighting.seenAtElapsed < FOREIGN_WINDOW_MS &&
                    it.sighting.rssi < NEARBY_CASE_RSSI
            },
        )
    }

    val state = combine(caseKeys, nearby, scanProblem, probe, logLines) { keys, signals, problem, probeState, lines ->
        reportKeyCount = keys.size
        State(
            hasProfileKey = keys.isNotEmpty(),
            scanProblem = problem,
            items = signals.items,
            foreignCaseCount = signals.foreignCaseCount,
            probe = probeState,
            log = lines,
        )
    }.asLiveState()

    fun ring(itemId: String) {
        if (probeJob?.isActive == true) return
        val target = tracked[itemId] ?: return
        if (target.toItem(timeSource.elapsedRealtime())?.canRing != true) return
        val sighting = target.sighting
        log(TAG, INFO) { "ring($itemId)" }

        probeJob = vmScope.launch {
            probe.value = Probe.Running(itemId, CaseSoundProbe.Phase.CONNECTING)
            appendLog("--- ${sighting.describe(timeSource.elapsedRealtime())}")
            val outcome = try {
                var reported: CaseSoundProbe.Outcome? = null
                soundProbe.run(sighting.device, sighting.protocolOrder(), sighting.isConnectable).collect { event ->
                    when (event) {
                        is CaseSoundProbe.Event.Log -> appendLog(event.line)
                        is CaseSoundProbe.Event.Progress -> probe.value = Probe.Running(itemId, event.phase)
                        is CaseSoundProbe.Event.Finished -> reported = event.outcome
                    }
                }
                reported ?: CaseSoundProbe.Outcome.FAILED
            } catch (e: CancellationException) {
                appendLog("Stopped")
                probe.value = Probe.Idle
                throw e
            } catch (e: Exception) {
                log(TAG, WARN) { "Probe failed: ${e.asLog()}" }
                appendLog("Failed: $e")
                CaseSoundProbe.Outcome.FAILED
            }
            appendLog("Result: $outcome")
            probe.value = Probe.Done(itemId, outcome)
        }
    }

    fun stopRinging() {
        log(TAG, INFO) { "stopRinging()" }
        probeJob?.cancel()
    }

    fun rescan() {
        log(TAG, INFO) { "rescan()" }
        census.clear()
        rescanRequests.update { it + 1 }
    }

    fun clearLog() {
        logLines.value = emptyList()
        probe.update { if (it is Probe.Done) Probe.Idle else it }
    }

    fun copyLog() {
        val now = timeSource.elapsedRealtime()
        val report = buildString {
            appendLine("CAPod ${BuildConfigWrap.VERSION_DESCRIPTION}")
            appendLine(
                "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
            )
            appendLine("Profiles with a key: ${reportKeyCount}")
            appendLine("Signals:")
            tracked.values
                .sortedByDescending { it.sighting.seenAtElapsed }
                .take(REPORT_SIGNAL_LIMIT)
                .forEach { appendLine("- ${it.sighting.describe(now)}, seen ${it.hits}x") }
            appendLine("Apple frames on the air (type/prefix):")
            census.summary().forEach { appendLine("- $it") }
            appendLine("Case broadcasts (raw):")
            census.caseSamples().forEach { appendLine("- $it") }
            appendLine("Log:")
            logLines.value.forEach { appendLine(it) }
        }
        clipboardHelper.copyToClipboard(report)
        events.tryEmit(Event.LogCopied)
    }

    private fun appendLog(line: String) {
        val stamped = "${LocalTime.now().format(LOG_TIME)} $line"
        logLines.update { (it + stamped).takeLast(MAX_LOG_LINES) }
    }

    private fun missesPermission(): Boolean = Permission.entries.any {
        (it.isScanBlocking || it == Permission.BLUETOOTH_CONNECT) && it.isRequired(context)
    }

    private fun Map<String, Tracked>.updatedWith(sighting: Sighting): Map<String, Tracked> {
        val id = sighting.trackingId()
        val kept = when {
            size > PRUNE_THRESHOLD -> filterValues { sighting.seenAtElapsed - it.sighting.seenAtElapsed < RETENTION_MS }
            else -> this
        }
        return kept + (id to Tracked(id = id, sighting = sighting, hits = (this[id]?.hits ?: 0) + 1))
    }

    // A case keeps its identity across address rotations, anything else is only known by address.
    private fun Sighting.trackingId(): String = when (val target = target) {
        is Target.OwnCase -> "case:${target.beacon.profileId}"
        is Target.ForeignCase -> "foreign:$address"
        is Target.FindMy -> "findmy:$address"
    }

    private fun Tracked.toItem(now: Long): Item? {
        val age = now - sighting.seenAtElapsed
        return when (val target = sighting.target) {
            is Target.OwnCase -> Item(
                id = id,
                kind = Item.Kind.OWN_CASE,
                label = target.beacon.label,
                rssi = sighting.rssi,
                ageSeconds = age / 1000,
                isConnectable = sighting.isConnectable,
                caseBattery = target.beacon.case,
                canRing = true,
            ).takeIf { age < RETENTION_MS }

            is Target.FindMy -> Item(
                id = id,
                kind = when (target.beacon.deviceType) {
                    FindMyBeacon.DeviceType.AIRPODS -> Item.Kind.FIND_MY_AIRPODS
                    else -> Item.Kind.FIND_MY_ACCESSORY
                },
                label = sighting.address.redactedForLogs(),
                rssi = sighting.rssi,
                ageSeconds = age / 1000,
                isConnectable = sighting.isConnectable,
                caseBattery = null,
                canRing = target.beacon.isSeparated,
            ).takeIf { age < FIND_MY_WINDOW_MS }

            // A case no key opens can still be the user's own: the key may not fit this model. Only
            // one within arm's reach is offered, so a stranger's case across the room is not.
            is Target.ForeignCase -> Item(
                id = id,
                kind = Item.Kind.NEARBY_CASE,
                label = sighting.address.redactedForLogs(),
                rssi = sighting.rssi,
                ageSeconds = age / 1000,
                isConnectable = sighting.isConnectable,
                caseBattery = null,
                canRing = true,
            ).takeIf { age < FOREIGN_WINDOW_MS && sighting.rssi >= NEARBY_CASE_RSSI }
        }
    }

    private fun Sighting.protocolOrder(): List<CaseSoundProbe.Protocol> = when (val target = target) {
        is Target.FindMy -> when (target.beacon.deviceType) {
            FindMyBeacon.DeviceType.AIRPODS -> AIRPODS_ORDER
            else -> CaseSoundProbe.Protocol.entries
        }

        else -> AIRPODS_ORDER
    }

    private fun Sighting.describe(now: Long): String {
        val what = when (val target = target) {
            is Target.OwnCase -> "own case, battery case/left/right=" +
                listOf(target.beacon.case, target.beacon.left, target.beacon.right).joinToString("/") { it.short() }
            is Target.ForeignCase -> "foreign case"
            is Target.FindMy -> "find my ${target.beacon.deviceType}, " +
                "status=0x${target.beacon.status.toString(16)}, separated=${target.beacon.isSeparated}"
        }
        return "$what, addr=${address.redactedForLogs()}, rssi=$rssi, connectable=$isConnectable, " +
            "age=${(now - seenAtElapsed) / 1000}s, services=$advertisedServices"
    }

    private fun BatteryReading?.short(): String = when {
        this == null -> "?"
        isCharging -> "$percent%+"
        else -> "$percent%"
    }

    companion object {
        private const val UI_SAMPLE_MS = 500L
        private const val TICK_MS = 1_000L
        private const val RETENTION_MS = 5 * 60 * 1000L
        private const val FIND_MY_WINDOW_MS = 60 * 1000L
        private const val FOREIGN_WINDOW_MS = 30 * 1000L
        private const val NEARBY_CASE_RSSI = -65
        private const val PRUNE_THRESHOLD = 64
        private const val MAX_LOG_LINES = 400
        private const val REPORT_SIGNAL_LIMIT = 20

        // AirPods answer on the Find My service first, see AirGuard's AirPods type.
        private val AIRPODS_ORDER = listOf(
            CaseSoundProbe.Protocol.FIND_MY,
            CaseSoundProbe.Protocol.DULT,
            CaseSoundProbe.Protocol.AIRTAG,
        )
        private val LOG_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
