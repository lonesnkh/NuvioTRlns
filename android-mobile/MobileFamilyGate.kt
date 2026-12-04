package org.nuviotrlns.phone

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nuvio.app.App
import com.nuvio.app.AppGateController
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONObject

private data class FamilyMember(val id: String, val name: String, val locked: Boolean)
private data class FamilyAccess(val root: FamilySync, val members: List<FamilyMember>, val account: String)
private val familyArchive = FamilyMember("00000000-0000-0000-0000-000000000000", "Aile arşivi", false)

private class MobileFamilyConnection(context: Context, private val configuredOrigin: String) {
    private val vault = LinkVault(context.applicationContext)

    suspend fun restore(): FamilyAccess? = withContext(Dispatchers.IO) {
        val link = vault.read()
        if (link.isEmpty() && vault.read("sync").isEmpty()) return@withContext null
        val api = FamilyApi(link)
        validateOrigin(api.origin().toString())
        open(api)
    }

    suspend fun connect(enteredOrigin: String, enteredKey: String): FamilyAccess = withContext(Dispatchers.IO) {
        val address = EndpointPolicy.workerOrigin(enteredOrigin).toString()
        validateOrigin(address)
        val login = FamilyApi.connect(address, enteredKey)
        val next = login.sync().getString("account")
        val current = vault.read("sync").takeIf(String::isNotEmpty)?.let { JSONObject(it).getString("account") }
        require(current == null || current == next) { "Aile hesabı eşleşmedi" }
        FamilySync.save(vault, login)
        open(login.api())
    }

    private fun validateOrigin(origin: String) {
        require(configuredOrigin.isEmpty() || configuredOrigin == origin)
    }

    private fun open(api: FamilyApi): FamilyAccess {
        val session = checkNotNull(FamilySync.open(vault, api))
        val rows = session.profiles()
        val account = UUID.fromString(JSONObject(vault.read("sync")).getString("account")).toString()
        val members = (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            FamilyMember(UUID.fromString(row.getString("id")).toString(), row.getString("name"), row.getBoolean("locked"))
        }
        return FamilyAccess(session, members + familyArchive, account)
    }

    suspend fun unlock(access: FamilyAccess, member: FamilyMember, pin: String): Pair<Int, FamilySync> =
        withContext(Dispatchers.IO) {
            val profile = if (member == familyArchive) access.root else {
                val ticket = access.root.openProfile(member.id, if (member.locked) pin else null)
                require(ticket.isNotBlank())
                access.root.forProfile(member.id, ticket)
            }
            // Indices belong to this device and never change when the server list is reordered.
            val slot = "mobile-profile-indices"
            val table = vault.read(slot).takeIf(String::isNotEmpty)?.let(::JSONObject) ?: JSONObject()
            val key = "${access.account}/${member.id}"
            val index = if (table.has(key)) table.getInt(key) else {
                var candidate = 1001
                while (table.keys().asSequence().any { table.getInt(it) == candidate }) candidate++
                vault.write(slot, table.put(key, candidate).toString())
                candidate
            }
            index to profile
        }
}

@Composable
internal fun MobileFamilyGate(context: Context, configuredOrigin: String) {
    val connection = remember(context, configuredOrigin) { MobileFamilyConnection(context, configuredOrigin) }
    val controller = remember { AppGateController() }
    val operation = remember { Mutex() }
    val scope = rememberCoroutineScope()
    var access by remember { mutableStateOf<FamilyAccess?>(null) }
    var active by remember { mutableStateOf<Pair<Int, FamilySync>?>(null) }
    var activeData by remember { mutableStateOf<MobileFamilyProfileData.Snapshot?>(null) }
    var member by remember { mutableStateOf<FamilyMember?>(null) }
    var origin by remember { mutableStateOf(configuredOrigin) }
    var key by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf("") }

    suspend fun attempt(block: suspend () -> Unit) {
        if (!operation.tryLock()) return
        busy = true
        failure = ""
        try { block() }
        catch (error: CancellationException) { throw error }
        catch (error: HttpJson.Rejected) {
            failure = when (error.status) {
                429 -> "Deneme sınırı doldu. Bir süre sonra tekrar deneyin."
                403 -> if (member?.locked == true) "PIN doğrulanamadı." else "Aile erişimi doğrulanamadı."
                else -> "Aile hizmetine bağlanılamadı."
            }
        } catch (_: Exception) { failure = "Aile bağlantısı doğrulanamadı." }
        finally { busy = false; operation.unlock() }
    }

    LaunchedEffect(connection) {
        MobileFamilyProgress.lock()
        MobileFamilySubtitles.lock()
        MobileFamilyCatalog.lock()
        attempt { access = connection.restore() }
    }
    LaunchedEffect(controller) {
        controller.profileSelectionRequests.collect {
            MobileFamilyProgress.lock()
            MobileFamilySubtitles.lock()
            MobileFamilyCatalog.lock()
            active = null
            activeData = null
            member = null
            pin = ""
        }
    }

    fun enter(selected: FamilyMember, enteredPin: String) {
        val household = access ?: return
        scope.launch {
            attempt {
                val opened = connection.unlock(household, selected, enteredPin)
                val profileData = MobileFamilyProfileData.read(opened.second)
                val progress = try { MobileFamilyProgress.read(opened.second) }
                catch (error: CancellationException) { throw error }
                catch (_: Exception) { MobileFamilyProgress.Snapshot() }
                ProfileRepository.activateFamilyProfile(NuvioProfile(
                    id = selected.id, userId = household.account, profileIndex = opened.first, name = selected.name,
                    usesPrimaryAddons = true, usesPrimaryPlugins = true, pinEnabled = selected.locked,
                ))
                WatchProgressRepository.applyExternalProgress(progress.entries)
                MobileFamilyProfileData.apply(context, opened.first, profileData, legacyArchive = selected == familyArchive)
                MobileFamilyCatalog.activate(context)
                MobileFamilySubtitles.activate(context, opened.first)
                MobileFamilyProgress.activate(opened.first, opened.second, progress)
                activeData = profileData
                active = opened
                pin = ""
            }
        }
    }

    if (active != null) {
        LaunchedEffect(context) {
            MobileRepoMigration.importExisting(context)
        }
        LaunchedEffect(active, activeData) {
            val index = active?.first ?: return@LaunchedEffect
            activeData?.let { MobileFamilyProfileData.enrichTitles(context, index, it) }
        }
        App(bypassAppGate = true, appGateController = controller)
    } else NuvioTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (access == null) "Aile hesabı" else "Kim izliyor?", style = MaterialTheme.typography.headlineMedium)
                if (access == null) {
                    if (configuredOrigin.isEmpty()) {
                        OutlinedTextField(origin, { origin = it }, label = { Text("Aile sunucusu") }, singleLine = true)
                    }
                    OutlinedTextField(key, { key = it }, label = { Text("Aile erişim anahtarı") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation())
                    Button(enabled = !busy && key.isNotBlank(), onClick = {
                        val enteredKey = key
                        key = ""
                        scope.launch { attempt { access = connection.connect(origin, enteredKey) } }
                    }) { Text("Bağlan") }
                    if (failure.isNotEmpty()) {
                        Button(enabled = !busy, onClick = {
                            scope.launch { attempt { access = connection.restore() } }
                        }) { Text("Kayıtlı oturumu yeniden dene") }
                    }
                } else if (member?.locked == true) {
                    OutlinedTextField(pin, { if (it.length <= 4 && it.all { ch -> ch in '0'..'9' }) pin = it },
                        label = { Text("Profil PIN’i") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                    Button(enabled = !busy && pin.length == 4, onClick = {
                        val enteredPin = pin
                        pin = ""
                        member?.let { enter(it, enteredPin) }
                    }) { Text("Profili aç") }
                    Button(enabled = !busy, onClick = { member = null; pin = ""; failure = "" }) { Text("Profiller") }
                } else {
                    val members = access?.members.orEmpty()
                    members.forEach { row ->
                        Button(enabled = !busy, onClick = {
                            member = row
                            failure = ""
                            if (!row.locked) enter(row, "")
                        }) { Text(row.name) }
                    }
                }
                if (busy) Text("Bağlantı denetleniyor")
                if (failure.isNotEmpty()) Text(failure, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
