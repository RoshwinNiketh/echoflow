package com.echoflow.storage

import android.util.AtomicFile
import com.echoflow.flow.*
import com.echoflow.reporting.RunLog
import com.echoflow.util.EchoFlowJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File

@Serializable data class StoreEnvelope(val version: Int = 1, val flows: List<Flow>, val recentRuns: List<RunLog>)

object StorageCodec {
    fun encode(value: StoreEnvelope): String {
        require(value.version == 1 && value.flows.size <= 100 && value.recentRuns.size <= 20)
        value.flows.forEach(FlowValidator::requireValid)
        require(value.flows.map { it.id }.distinct().size == value.flows.size)
        require(value.recentRuns.all { it.terminalState != null && it.continuation == null })
        require(value.recentRuns.all { it.steps.size <= 221 && it.endedAtEpochMs != null && it.endedAtEpochMs >= it.startedAtEpochMs &&
            (it.terminalState != com.echoflow.reporting.TerminalState.COMPLETED_TO_BOUNDARY ||
                (it.reason == com.echoflow.reporting.StopReason.CREDENTIAL_BOUNDARY && it.steps.any { s -> s.state == com.echoflow.reporting.StepState.NOT_DISPATCHED })) })
        return EchoFlowJson.format.encodeToString(value).also { require(it.length <= 2_000_000) }
    }
    fun decode(raw: String): StoreEnvelope {
        require(raw.length <= 2_000_000)
        val tree = EchoFlowJson.format.parseToJsonElement(raw).jsonObject
        require(tree["version"]?.jsonPrimitive?.int == 1)
        tree["flows"]!!.jsonArray.forEach { require(it.jsonObject["schemaVersion"]?.jsonPrimitive?.int == 3) }
        return EchoFlowJson.format.decodeFromString<StoreEnvelope>(raw).also { encode(it) }
    }
}

/** Small transactional private-file repository; AtomicFile recovers interrupted writes. No raw UI API. */
class FlowRepository(file: File) {
    private val disk = AtomicFile(file)
    private var data: StoreEnvelope = if (file.exists() || File(file.path + ".bak").exists()) StorageCodec.decode(disk.openRead().bufferedReader().use { it.readText() })
        else StoreEnvelope(flows = emptyList(), recentRuns = emptyList())
    @Synchronized fun list(): List<Flow> = data.flows.toList()
    @Synchronized fun get(id: String): Flow? = data.flows.find { it.id == id }
    @Synchronized fun lastRun(): RunLog? = data.recentRuns.lastOrNull()
    @Synchronized fun save(flow: Flow) { FlowValidator.requireValid(flow); update(data.copy(flows = data.flows.filterNot { it.id == flow.id } + flow)) }
    @Synchronized fun delete(id: String) { update(data.copy(flows = data.flows.filterNot { it.id == id })) }
    @Synchronized fun clear() { update(StoreEnvelope(flows = emptyList(), recentRuns = emptyList())) }
    @Synchronized fun record(run: RunLog) { update(data.copy(recentRuns = (data.recentRuns + run.copy(continuation = null)).takeLast(20))) }
    private fun update(next: StoreEnvelope) {
        val bytes = StorageCodec.encode(next).toByteArray(Charsets.UTF_8)
        val stream = disk.startWrite()
        try { stream.write(bytes); disk.finishWrite(stream); data = StorageCodec.decode(bytes.toString(Charsets.UTF_8)) }
        catch (e: Exception) { disk.failWrite(stream); throw e }
    }
}
