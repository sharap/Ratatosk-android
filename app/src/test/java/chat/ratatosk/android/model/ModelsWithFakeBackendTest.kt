package chat.ratatosk.android.model

import android.app.Application
import chat.ratatosk.android.data.SettingsRepository
import chat.ratatosk.android.fake.FakeBackend
import chat.ratatosk.android.fake.FakeClient
import chat.ratatosk.android.fake.FakeSecrets
import chat.ratatosk.android.fake.FakeCompanion
import chat.ratatosk.android.ui.model.ChatsModel
import chat.ratatosk.android.ui.model.ClientModel
import chat.ratatosk.android.ui.model.ContactsModel
import chat.ratatosk.android.ui.model.FilesModel
import chat.ratatosk.android.ui.model.GroupsModel
import chat.ratatosk.android.ui.model.PairingModel
import chat.ratatosk.android.ui.model.SessionContext
import chat.ratatosk.android.ui.model.TransportsModel
import chat.ratatosk.android.util.toHexString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ratatosk.core.FfiEvent
import org.ratatosk.core.FfiFileWaitReason
import org.ratatosk.core.FfiMessage
import java.util.Collections

/**
 * Модели поверх подставного ядра: без библиотеки, без сети, без телефона.
 *
 * Главное здесь — куда уходят команды. Во втором экране клиента нет вовсе,
 * и команда, ушедшая в него, не «не сработает», а бросит исключение,
 * которое модель проглотит в `catch` и запишет в журнал: снаружи это
 * выглядит как «кнопка не работает», без единого слова о причине.
 */
class ModelsWithFakeBackendTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private val dataDir: java.io.File = java.nio.file.Files.createTempDirectory("ratatosk-test").toFile()

    /**
     * Приложение ровно в той мере, в какой его трогают модели: настройки
     * живут в `DataStore`, а тому нужен каталог. Всё остальное в сборке
     * для проверок не подделано и честно падает, если его позвать.
     */
    private inner class TestApp : Application() {
        override fun getApplicationContext(): android.content.Context = this
        override fun getFilesDir(): java.io.File = this@ModelsWithFakeBackendTest.dataDir
        override fun getCacheDir(): java.io.File = this@ModelsWithFakeBackendTest.dataDir
        // `DataStore` спрашивает и его — на устройстве это корень данных приложения.
        override fun getDataDir(): java.io.File = this@ModelsWithFakeBackendTest.dataDir
    }

    private val app: Application = TestApp()

    private val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private inner class RecordingClient : FakeClient() {
        override fun `channelRequests`(`chatId`: kotlin.ByteArray): List<org.ratatosk.core.FfiChannelRequest> {
            calls += "client.channelRequests:${chatId.toHexString()}"
            return listOf(
                org.ratatosk.core.FfiChannelRequest(
                    who = byteArrayOf(5, 5),
                    name = "Проситель",
                    receivedMs = 1UL,
                )
            )
        }

        override fun `channelAdmits`(`chatId`: kotlin.ByteArray): List<org.ratatosk.core.FfiChannelAdmit> {
            calls += "client.channelAdmits:${chatId.toHexString()}"
            return emptyList()
        }

        override fun `admitToChannel`(`chatId`: kotlin.ByteArray, `peerIk`: kotlin.ByteArray) {
            calls += "client.admitToChannel:${chatId.toHexString()}:${peerIk.toHexString()}"
        }

        override fun `previewChannel`(`uri`: kotlin.String) {
            calls += "client.previewChannel:$uri"
        }

        override fun `fetchYggPeers`(
            `region`: kotlin.String,
            `country`: kotlin.String,
        ): List<kotlin.String> {
            calls += "client.fetchYggPeers:$region:$country"
            return peerListAnswer()
        }

        override fun `yggPeerCountries`(`region`: kotlin.String): List<kotlin.String> {
            calls += "client.yggPeerCountries:$region"
            return peerListAnswer()
        }

        override fun `fetchNostrRelays`(
            `countries`: List<kotlin.String>,
        ): List<org.ratatosk.core.FfiRelayCandidate> {
            calls += "client.fetchNostrRelays:${countries.joinToString(",")}"
            return relayAnswer()
        }

        override fun `fetchMailServers`(): List<org.ratatosk.core.FfiMailServer> {
            calls += "client.fetchMailServers"
            return mailServerAnswer()
        }

        override fun `setNostrRelays`(`relays`: List<kotlin.String>) {
            calls += "client.setNostrRelays:${relays.joinToString(",")}"
        }

        override fun `setNostrDirect`(`direct`: kotlin.Boolean) {
            calls += "client.setNostrDirect:$direct"
        }

        override fun `transportEnabled`(`transport`: org.ratatosk.core.FfiTransport): Boolean =
            transport == org.ratatosk.core.FfiTransport.ONION && torIsOn

        override fun `setYggPeers`(`peers`: List<kotlin.String>) {
            calls += "client.setYggPeers:${peers.joinToString(",")}"
        }

        override fun `setYggMode`(`mode`: org.ratatosk.core.FfiYggMode) {
            calls += "client.setYggMode:$mode"
        }

        override fun `setTransportEnabled`(
            `transport`: org.ratatosk.core.FfiTransport,
            `enabled`: kotlin.Boolean,
        ) {
            calls += "client.setTransportEnabled:$transport:$enabled"
        }

        override fun `networkChanged`() {
            calls += "client.networkChanged"
        }

        override fun `messagesBefore`(
            `chatId`: kotlin.ByteArray,
            `before`: kotlin.ByteArray,
            `limit`: kotlin.UInt,
        ): List<FfiMessage> {
            calls += "client.messagesBefore:${before.toHexString()}:$limit"
            return olderPage
        }

        override fun `pullOlderHistory`(`chatId`: kotlin.ByteArray) {
            calls += "client.pullOlderHistory:${chatId.toHexString()}"
        }

        override fun `setSeeding`(`chatId`: kotlin.ByteArray, `mode`: org.ratatosk.core.FfiSeeding) {
            calls += "client.setSeeding:$mode"
        }

        override fun `seedingMode`(`chatId`: kotlin.ByteArray): org.ratatosk.core.FfiSeeding =
            org.ratatosk.core.FfiSeeding.QUIET

        override fun `channelSeeds`(`chatId`: kotlin.ByteArray): List<org.ratatosk.core.FfiChannelSeed> = emptyList()

        override fun `sharingLevel`(`chatId`: kotlin.ByteArray): org.ratatosk.core.FfiSharingLevel =
            org.ratatosk.core.FfiSharingLevel.EVERYONE

        override fun `setSharingLevel`(
            `chatId`: kotlin.ByteArray?,
            `level`: org.ratatosk.core.FfiSharingLevel?,
        ) {
            calls += "client.setSharingLevel:$level"
        }

        override fun `channelGrants`(`chatId`: kotlin.ByteArray): List<org.ratatosk.core.FfiChannelGrant> {
            calls += "client.channelGrants:${chatId.toHexString()}"
            return emptyList()
        }

        override fun `setChannelRight`(
            `chatId`: kotlin.ByteArray,
            `who`: kotlin.ByteArray,
            `rights`: org.ratatosk.core.FfiChannelRights,
            `untilMs`: kotlin.ULong,
        ) {
            val what = listOfNotNull(
                "писать".takeIf { rights.write },
                "впускать".takeIf { rights.admit },
                "исключать".takeIf { rights.evict },
                "править".takeIf { rights.edit },
            ).joinToString("+").ifEmpty { "ничего" }
            calls += "client.setChannelRight:${who.toHexString()}:$what:срок=${untilMs > 0UL}"
        }

        override fun `mergeContacts`(
            `archive`: kotlin.String,
            `unlock`: org.ratatosk.core.FfiArchiveUnlock,
            `scratchDir`: kotlin.String,
        ): org.ratatosk.core.FfiMerged {
            calls += "client.mergeContacts:$archive:черновик=${java.io.File(scratchDir).isDirectory}"
            return org.ratatosk.core.FfiMerged(ownGraph = false, added = 2UL, known = 1UL, refused = 0UL)
        }

        override fun `setAvatar`(`bytes`: kotlin.ByteArray?) {
            calls += "client.setAvatar:${bytes?.size ?: "null"}"
        }

        override fun `sendText`(`chatId`: kotlin.ByteArray, `text`: kotlin.String) {
            calls += "client.sendText:${chatId.toHexString()}:$text"
        }

        override fun `acceptFile`(`fileId`: kotlin.ByteArray) {
            calls += "client.acceptFile:${fileId.toHexString()}"
        }

        override fun `pauseFile`(`fileId`: kotlin.ByteArray) {
            calls += "client.pauseFile:${fileId.toHexString()}"
        }

        override fun `messages`(`chatId`: kotlin.ByteArray, `limit`: kotlin.UInt): List<FfiMessage> {
            calls += "client.messages:${chatId.toHexString()}"
            return currentPage
        }

        override fun `setChatNotify`(
            `chatId`: kotlin.ByteArray,
            `silent`: kotlin.Boolean,
            `untilMs`: kotlin.ULong,
        ) {
            calls += "client.setChatNotify:${chatId.toHexString()}:молчать=$silent:срок=${untilMs > 0UL}"
            // Ядро считает срок само; подставное — тоже, и ровно так же.
            notifyRecord = org.ratatosk.core.FfiNotify(
                silent = silent,
                untilMs = untilMs,
                speaksNow = !silent,
            )
        }

        override fun `chatNotify`(`chatId`: kotlin.ByteArray): org.ratatosk.core.FfiNotify {
            calls += "client.chatNotify:${chatId.toHexString()}"
            return notifyRecord
        }
    }

    private inner class RecordingCompanion : FakeCompanion() {
        override fun `sendText`(`chatId`: kotlin.ByteArray, `text`: kotlin.String) {
            calls += "phone.sendText:${chatId.toHexString()}:$text"
        }

        override fun `acceptFile`(`fileId`: kotlin.ByteArray) {
            calls += "phone.acceptFile:${fileId.toHexString()}"
        }

        override fun `pauseFile`(`fileId`: kotlin.ByteArray) {
            calls += "phone.pauseFile:${fileId.toHexString()}"
        }

        override fun `history`(`chatId`: kotlin.ByteArray, `limit`: kotlin.UInt, `before`: kotlin.ByteArray?) {
            calls += "phone.history:${chatId.toHexString()}"
        }
    }

    private val backend = FakeBackend()
    private val secrets = FakeSecrets()

    /** Что отдаст ядро на просьбу о более раннем окне. */
    private var olderPage: List<FfiMessage> = emptyList()

    /** Что уже показано: окно, которое отдаёт `messages`. */
    private var currentPage: List<FfiMessage> = emptyList()

    /** Чем ядро отвечает на поход за публичным списком пиров (0.2.7). */
    private var peerListAnswer: () -> List<String> = { emptyList() }

    /** Чем ядро отвечает на поход за реле поближе (0.3, дополнение). */
    private var relayAnswer: () -> List<org.ratatosk.core.FfiRelayCandidate> = { emptyList() }

    /** Чем ядро отвечает на поход за перечнем chatmail-серверов (0.5). */
    private var mailServerAnswer: () -> List<org.ratatosk.core.FfiMailServer> = { emptyList() }

    /**
     * Включён ли Tor, по мнению ядра.
     *
     * Умолчание — выключен: ровно так заводится новый аккаунт, и именно
     * этот случай решает, каким путём пойдёт nostr.
     */
    private var torIsOn = false

    /** Что ядро думает об уведомлениях чата (§14). */
    private var notifyRecord = org.ratatosk.core.FfiNotify(
        silent = false,
        untilMs = 0UL,
        speaksNow = true,
    )

    private fun session(companion: Boolean = false): SessionContext {
        backend.isCompanion = companion
        backend.clientImpl = RecordingClient()
        backend.companionImpl = RecordingCompanion()
        return SessionContext(
            app = app,
            scope = scope,
            settings = SettingsRepository(app),
            core = backend,
            secrets = secrets,
            strings = { "строка:$it" },
        )
    }

    /**
     * Модели возвращаются в главный поток, чтобы состояние менялось в одном
     * месте. В проверках главного потока нет — подставляем свой.
     */
    @Before
    fun setUpMainDispatcher() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        // Главный поток отпускается последним, и не раньше, чем корутины
        // проверки **закончились**, а не просто получили отмену.
        //
        // Отменить мало: отмена согласная, и корутина, занятая делом
        // на потоке ввода-вывода, доходит до `Dispatchers.Main` уже после
        // `resetMain`. Следующая проверка падала тогда на своём `setMain`
        // с «Dispatchers.Main is used concurrently with setting it» — то есть
        // на чужой работе, доставшейся ей от предыдущей, раз на двадцать
        // прогонов. Поэтому здесь ждут завершения.
        //
        // Срок на ожидание — чтобы зависшая корутина валила свою проверку,
        // а не вешала весь прогон: лестница должна кончаться.
        runBlocking {
            withTimeoutOrNull(5_000) {
                scope.coroutineContext[Job]?.cancelAndJoin()
            }
        }
        scope.cancel()
        Dispatchers.resetMain()
        dataDir.deleteRecursively()
    }

    /** Снимок: список пополняют корутины моделей, и обход живого падает. */
    private fun seen(): List<String> = synchronized(calls) { calls.toList() }

    private fun waitUntil(what: String, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 2000
        while (System.currentTimeMillis() < deadline) {
            if (check()) return
            Thread.sleep(5)
        }
        val error = if (::accountsSession.isInitialized) accountsSession.error.value else null
        throw AssertionError("не дождались: $what; было: ${seen()}; секреты: ${secrets.calls}; ошибка: $error")
    }

    private val chatA = byteArrayOf(1, 2, 3)
    private val fileA = byteArrayOf(9, 9)

    @Test
    fun commandsOfTheFullClientGoToTheClient() {
        val s = session(companion = false)
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})
        val files = FilesModel(s) { chats.loadMessages(it) }

        chats.sendText(chatA, "привет")
        files.acceptFile(chatA, fileA)
        files.pauseFile(chatA, fileA)

        // Ждём названные команды, а не «три любых записи». Счёт
        // засчитывал чужое: приём файла тянет за собой перечитывание
        // переписки, и трёх записей набиралось раньше, чем успевала уйти
        // отправка. Проверка падала одна на десяток прогонов, и список
        // в отчёте был без `sendText` — то есть на пустом месте.
        waitUntil("команды дошли до клиента") {
            val sent = seen()
            sent.contains("client.sendText:${chatA.toHexString()}:привет") &&
                sent.contains("client.acceptFile:${fileA.toHexString()}") &&
                sent.contains("client.pauseFile:${fileA.toHexString()}")
        }
        assertTrue(seen().toString(), seen().contains("client.sendText:${chatA.toHexString()}:привет"))
        assertTrue(seen().toString(), seen().contains("client.acceptFile:${fileA.toHexString()}"))
        assertTrue(seen().toString(), seen().contains("client.pauseFile:${fileA.toHexString()}"))
        assertTrue("во втором экране делать нечего: ${seen()}", seen().none { it.startsWith("phone.") })
    }

    @Test
    fun commandsOfTheSecondScreenGoToThePhone() {
        val s = session(companion = true)
        s._isCompanionLinked.value = true
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})
        val files = FilesModel(s) { chats.loadMessages(it) }

        chats.sendText(chatA, "привет")
        files.acceptFile(chatA, fileA)
        files.pauseFile(chatA, fileA)
        chats.loadMessages(chatA)

        // Как и выше: ждём названные команды, а не счёт записей.
        waitUntil("команды дошли до телефона") {
            val sent = seen()
            sent.contains("phone.sendText:${chatA.toHexString()}:привет") &&
                sent.contains("phone.acceptFile:${fileA.toHexString()}") &&
                sent.contains("phone.pauseFile:${fileA.toHexString()}") &&
                sent.contains("phone.history:${chatA.toHexString()}")
        }
        assertTrue(seen().toString(), seen().contains("phone.sendText:${chatA.toHexString()}:привет"))
        assertTrue(seen().toString(), seen().contains("phone.acceptFile:${fileA.toHexString()}"))
        assertTrue(seen().toString(), seen().contains("phone.pauseFile:${fileA.toHexString()}"))
        assertTrue(seen().toString(), seen().contains("phone.history:${chatA.toHexString()}"))
        assertTrue("клиента во втором экране нет: ${seen()}", seen().none { it.startsWith("client.") })
    }

    /** Во втором экране без связи команда не уходит, а объясняет почему. */
    @Test
    fun withoutTheLinkTheSecondScreenSaysSoInsteadOfSending() {
        val s = session(companion = true)
        s._isCompanionLinked.value = false
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})

        chats.sendText(chatA, "привет")

        waitUntil("ошибка показана") { s.error.value != null }
        assertTrue("отправлять было некуда: ${seen()}", seen().none { it.contains("sendText") })
    }

    /**
     * Принесённый список — предложение, а не настройка (0.2.7).
     *
     * Порядок источника сохраняется: узлы там сгруппированы по
     * владельцам, и перемешав их, экран лишил бы человека возможности
     * выбрать двух разных операторов.
     */
    @Test
    fun broughtPeerListIsNotASettingYet() {
        val s = session(companion = false)
        val transports = TransportsModel(s)
        peerListAnswer = { listOf("tcp://b.example:9001", "tcp://a.example:9001") }

        transports.fetchYggPeerList("europe", "germany")

        waitUntil("список принесён") {
            transports.yggPeerList.value is chat.ratatosk.android.ui.model.PeerListStep.Brought
        }
        val brought = transports.yggPeerList.value as chat.ratatosk.android.ui.model.PeerListStep.Brought
        assertEquals(listOf("tcp://b.example:9001", "tcp://a.example:9001"), brought.items)
        assertTrue(
            "принесённое не должно было стать настройкой: ${seen()}",
            seen().none { it.startsWith("client.setYggPeers") },
        )
    }

    /**
     * Отказ похода — ветка со словами ядра, а не полоса ошибки (0.2.7).
     *
     * Перечень стран необязателен: у источника предел запросов, и отказ
     * там обычное дело. Уйди он в общую полосу ошибок, человек читал бы
     * «что-то сломалось» там, где надо просто назвать страну самому.
     */
    @Test
    fun peerListRefusalIsABranchWithTheWordsOfTheCore() {
        val s = session(companion = false)
        val transports = TransportsModel(s)
        peerListAnswer = {
            throw org.ratatosk.core.RatatoskException.PeerList(
                org.ratatosk.core.FfiPeerListRefusal.INDEX_BUSY
            )
        }

        transports.fetchYggPeerCountries("europe")

        waitUntil("отказ разобран") {
            transports.yggPeerCountries.value is chat.ratatosk.android.ui.model.PeerListStep.Refused
        }
        val refused =
            transports.yggPeerCountries.value as chat.ratatosk.android.ui.model.PeerListStep.Refused
        assertEquals(org.ratatosk.core.FfiPeerListRefusal.INDEX_BUSY, refused.reason)
        assertEquals("отказ:INDEX_BUSY", refused.text)
        assertEquals("полоса ошибок тут не при чём", null, s.error.value)
    }

    /**
     * Помощник предлагает узлы, а включает их человек (0.2.5).
     *
     * Из принесённого берутся **разные** владельцы: три строки одного
     * оператора — это один узел и ни одного запасного.
     */
    @Test
    fun theAssistantProposesNearbyNodesAndTurnsNothingOn() {
        val s = session(companion = false)
        val transports = TransportsModel(s)
        val setup = chat.ratatosk.android.ui.model.NetworkSetupModel(s, transports)
        peerListAnswer = {
            listOf(
                "tls://one.example:443",
                "tcp://one.example:80",
                "tcp://two.example:9001",
                "tcp://three.example:9001",
            )
        }

        setup.lookInCountry("europe", "germany")

        waitUntil("узлы предложены") {
            setup.nearby.value is chat.ratatosk.android.ui.model.NearbyPeers.Found
        }
        val found = setup.nearby.value as chat.ratatosk.android.ui.model.NearbyPeers.Found
        assertEquals(
            listOf("tls://one.example:443", "tcp://two.example:9001", "tcp://three.example:9001"),
            found.peers,
        )
        assertTrue(
            "предложение не должно было ничего включить: ${seen()}",
            seen().none { it.startsWith("client.setYggPeers") || it.startsWith("client.setYggMode") },
        )
    }

    /**
     * Включение меша называет пиров **до** режима.
     *
     * Узел, поднятый без пиров, ни с кем не соединён, и ступень в этом
     * состоянии честно отвечает «не работает» (0.2.5). Порядок обещан
     * человеку, поэтому он и проверяется.
     */
    @Test
    fun turningTheMeshOnNamesThePeersBeforeTheMode() {
        val s = session(companion = false)
        val transports = TransportsModel(s)
        val setup = chat.ratatosk.android.ui.model.NetworkSetupModel(s, transports)

        setup.turnOnMesh(listOf("tcp://one.example:9001", "tcp://two.example:9001"))

        // Ждать надо **последнюю** команду, а не первую: иначе проверка
        // смотрит на недоделанную работу и краснеет на своей же гонке.
        waitUntil("ступень включена") {
            seen().any { it == "client.setTransportEnabled:YGG:true" }
        }
        val peersAt = seen().indexOfFirst { it.startsWith("client.setYggPeers") }
        val modeAt = seen().indexOfFirst { it.startsWith("client.setYggMode") }
        assertTrue("пиров не назвали вовсе: ${seen()}", peersAt >= 0)
        assertTrue("режим выставлен раньше пиров: ${seen()}", peersAt < modeAt)
    }

    /**
     * Реле тоже предлагаются, а не включаются (0.3.3).
     *
     * Страна приходит швом: в проверке телефона нет, а без неё ветка
     * осталась бы непроверенной.
     */
    @Test
    fun theAssistantProposesRelaysAndTurnsNothingOn() {
        val s = session(companion = false)
        val transports = TransportsModel(s)
        val setup = chat.ratatosk.android.ui.model.NetworkSetupModel(s, transports) { "DE" }
        relayAnswer = {
            listOf(
                org.ratatosk.core.FfiRelayCandidate("wss://one.example/", 70u, "DE"),
                org.ratatosk.core.FfiRelayCandidate("wss://two.example/", 90u, "DE"),
            )
        }

        setup.lookForNearbyRelays()

        waitUntil("реле предложены") {
            setup.nearbyRelays.value is chat.ratatosk.android.ui.model.NearbyRelays.Found
        }
        // Спрашиваем не одну страну: страна без годных реле — обычное
        // дело, и соседи по области идут тем же запросом.
        val asked = seen().first { it.startsWith("client.fetchNostrRelays:") }
        assertTrue("своя страна первая: $asked", asked.startsWith("client.fetchNostrRelays:DE,"))
        assertTrue("соседи по области добавлены: $asked", asked.split(",").size > 10)
        assertTrue(
            "предложение не должно было ничего включить: ${seen()}",
            seen().none { it.startsWith("client.setNostrRelays") },
        )
    }

    /**
     * Включение nostr называет реле **до** ступени.
     *
     * Ступень без реле честно не работает (FFI.md), и показывать
     * человеку эту секунду незачем.
     */
    @Test
    fun turningNostrOnNamesTheRelaysBeforeTheRung() {
        val s = session(companion = false)
        val transports = TransportsModel(s)
        val setup = chat.ratatosk.android.ui.model.NetworkSetupModel(s, transports) { "DE" }

        setup.turnOnNostr(listOf("wss://one.example/", "wss://two.example/"))

        waitUntil("ступень включена") {
            seen().any { it == "client.setTransportEnabled:NOSTR:true" }
        }
        val relaysAt = seen().indexOfFirst { it.startsWith("client.setNostrRelays") }
        val rungAt = seen().indexOfFirst { it == "client.setTransportEnabled:NOSTR:true" }
        assertTrue("реле не назвали вовсе: ${seen()}", relaysAt >= 0)
        assertTrue("ступень включили раньше реле: ${seen()}", relaysAt < rungAt)
    }

    /**
     * Без Tor ступень nostr идёт напрямую, и путь выбирается до неё.
     *
     * Умолчание ядра — через Tor, а у нового аккаунта Tor выключен:
     * `tls::dial` в таком случае отвечает `Unavailable`, и ступень
     * поднимается молча. Молчащая ступень хуже видимого адреса —
     * так сказано и в самом ядре.
     */
    @Test
    fun withoutTorNostrGoesStraightToTheRelays() {
        torIsOn = false
        val s = session(companion = false)
        val transports = TransportsModel(s)
        val setup = chat.ratatosk.android.ui.model.NetworkSetupModel(s, transports) { "DE" }

        setup.turnOnNostr(listOf("wss://one.example/"))

        waitUntil("ступень включена") {
            seen().any { it == "client.setTransportEnabled:NOSTR:true" }
        }
        val directAt = seen().indexOfFirst { it == "client.setNostrDirect:true" }
        val rungAt = seen().indexOfFirst { it == "client.setTransportEnabled:NOSTR:true" }
        assertTrue("путь не выбран вовсе: ${seen()}", directAt >= 0)
        assertTrue("ступень подняли раньше пути: ${seen()}", directAt < rungAt)
    }

    /**
     * С поднятым Tor путь не трогают.
     *
     * Прямое подключение показывает реле адрес устройства рядом
     * с постоянным ключом, и включать его там, где Tor работает,
     * значило бы разменять приватность ни на что.
     */
    @Test
    fun withTorOnTheRelayPathIsLeftAlone() {
        torIsOn = true
        val s = session(companion = false)
        val transports = TransportsModel(s)
        val setup = chat.ratatosk.android.ui.model.NetworkSetupModel(s, transports) { "DE" }

        setup.turnOnNostr(listOf("wss://one.example/"))

        waitUntil("ступень включена") {
            seen().any { it == "client.setTransportEnabled:NOSTR:true" }
        }
        assertTrue(
            "путь трогать было незачем: ${seen()}",
            seen().none { it.startsWith("client.setNostrDirect") },
        )
    }

    /**
     * Нашлось одно — ищем где угодно (0.3, дополнение).
     *
     * Принесено с устройства: в Корее у наблюдателя пятнадцать реле,
     * проверку проходят три, и все три одного владельца. Одно реле
     * след не делит (0.3.3), и останавливаться на нём нельзя.
     */
    @Test
    fun whenTheNeighbourhoodHasOnlyOneRelayTheSearchWidens() {
        val s = session(companion = false)
        val transports = TransportsModel(s)
        val setup = chat.ratatosk.android.ui.model.NetworkSetupModel(s, transports) { "KR" }
        var asked = 0
        relayAnswer = {
            asked += 1
            if (asked == 1) {
                listOf(org.ratatosk.core.FfiRelayCandidate("wss://one.example/", 257u, "KR"))
            } else {
                listOf(
                    org.ratatosk.core.FfiRelayCandidate("wss://far.example/", 341u, "JP"),
                    org.ratatosk.core.FfiRelayCandidate("wss://other.example/", 491u, "SG"),
                )
            }
        }

        setup.lookForNearbyRelays()

        waitUntil("поиск расширился") {
            (setup.nearbyRelays.value as? chat.ratatosk.android.ui.model.NearbyRelays.Found)
                ?.relays?.size == 2
        }
        val queries = seen().filter { it.startsWith("client.fetchNostrRelays:") }
        assertEquals("заходов должно быть два: $queries", 2, queries.size)
        assertEquals("второй — без стран, где угодно", "client.fetchNostrRelays:", queries[1])
    }

    /**
     * Перечень chatmail-серверов приносится в порядке источника
     * и ничего не заводит (0.5).
     *
     * Две вещи разом, и обе — требования FFI.md. Порядок: перечень ведут
     * авторы chatmail, и стоит нам пересортировать его хоть по имени, как
     * первая строка становится нашим советом. И «ничего не заводит»: ящик
     * заводится отдельной командой, когда человек выбрал сервер сам, —
     * сервер видит, какие адреса переписываются между собой и когда (§14).
     */
    @Test
    fun theMailServerListComesInTheSourceOrderAndRegistersNothing() {
        val s = session(companion = false)
        val transports = TransportsModel(s)
        mailServerAnswer = {
            listOf(
                org.ratatosk.core.FfiMailServer(
                    "nine.testrun.org",
                    "Germany, open to everyone",
                    "https://nine.testrun.org/new",
                ),
                org.ratatosk.core.FfiMailServer("arcanechat.me", "", "https://arcanechat.me/new"),
                org.ratatosk.core.FfiMailServer("c.chat.email", "Italy", "https://c.chat.email/new"),
            )
        }

        transports.fetchMailServers()

        waitUntil("перечень принесён") {
            transports.mailServers.value is chat.ratatosk.android.ui.model.MailServerStep.Brought
        }
        val brought = transports.mailServers.value
            as chat.ratatosk.android.ui.model.MailServerStep.Brought
        assertEquals(
            "порядок источника сохранён",
            listOf("nine.testrun.org", "arcanechat.me", "c.chat.email"),
            brought.servers.map { it.host },
        )
        assertTrue(
            "перечень не должен был ничего заводить: ${seen()}",
            seen().none { it.startsWith("client.createMailAccount") },
        )
    }

    /**
     * Отказ перечня остаётся веткой со словами ядра (0.5).
     *
     * Своего текста здесь писать нельзя: у трёх причин три разных
     * продолжения — «повторить позже», «назвать сервер самому и сообщить
     * нам», «почтовой ступени здесь нет», — и причина нужна экрану, чтобы
     * не предлагать «повторить» там, где повторять нечего.
     */
    @Test
    fun aRefusedMailServerListKeepsTheReasonAndTheCoreWords() {
        val s = session(companion = false)
        val transports = TransportsModel(s)
        mailServerAnswer = {
            throw org.ratatosk.core.RatatoskException.MailServerList(
                org.ratatosk.core.FfiMailServerListRefusal.SOURCE_SILENT,
            )
        }

        transports.fetchMailServers()

        waitUntil("отказ показан") {
            transports.mailServers.value is chat.ratatosk.android.ui.model.MailServerStep.Refused
        }
        val refused = transports.mailServers.value
            as chat.ratatosk.android.ui.model.MailServerStep.Refused
        assertEquals(
            "причина сохранена — по ней ветвится экран",
            org.ratatosk.core.FfiMailServerListRefusal.SOURCE_SILENT,
            refused.reason,
        )
        // Двойник ядра отвечает «отказ:<причина>»: проверяется, что текст
        // пришёл из ядра, а не написан здесь.
        assertEquals("слова ядра, а не свои", "отказ:SOURCE_SILENT", refused.text)
    }

    /**
     * Пустой ответ — это отказ, а не пустой перечень (0.5).
     *
     * Показать человеку пустое место и кнопку «завести» значило бы
     * предложить ему додумать, что случилось. Случилось ровно то, о чём
     * у ядра есть слова: ответ пришёл, а серверов в нём нет.
     */
    @Test
    fun anEmptyMailServerListIsRefusedWithTheChangedFormatWords() {
        val s = session(companion = false)
        val transports = TransportsModel(s)
        mailServerAnswer = { emptyList() }

        transports.fetchMailServers()

        waitUntil("отказ показан") {
            transports.mailServers.value is chat.ratatosk.android.ui.model.MailServerStep.Refused
        }
        val refused = transports.mailServers.value
            as chat.ratatosk.android.ui.model.MailServerStep.Refused
        assertEquals(
            org.ratatosk.core.FfiMailServerListRefusal.FORMAT_CHANGED,
            refused.reason,
        )
        assertEquals("слова ядра, а не свои", "отказ:FORMAT_CHANGED", refused.text)
    }

    private fun clientModel(
        s: SessionContext,
        files: FilesModel,
        chats: ChatsModel,
        channels: chat.ratatosk.android.ui.model.ChannelsModel = channelsModel(s),
    ): ClientModel {
        val groups = GroupsModel(s) {}
        return ClientModel(
            session = s,
            chats = chats,
            notify = chat.ratatosk.android.ui.model.NotifyModel(s),
            contacts = ContactsModel(s, groups, loadMessages = {}, openContact = {}),
            groups = groups,
            files = files,
            transports = TransportsModel(s),
            pairing = PairingModel(s),
            channels = channels,
            openCompanion = {},
            onCompanionMode = {},
        )
    }

    /**
     * Ход приёма и ход выкладывания сюда — разные вещи.
     *
     * `FileProgress` говорит, сколько собрал владелец файла; у второго
     * экрана это телефон, и у готового файла там всегда сто процентов.
     * Смешать их — значит показать полную полосу на файле, который сюда
     * ещё не приехал.
     */
    @Test
    fun receiveAndSaveProgressDoNotMix() {
        val s = session(companion = false)
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})
        val files = FilesModel(s) { chats.loadMessages(it) }
        val client = clientModel(s, files, chats)
        client.ensureClientEvents()

        val hex = fileA.toHexString()
        backend.eventFlow.tryEmit(FfiEvent.FileProgress(fileA, 3UL, 10UL))

        waitUntil("ход приёма отмечен") { files.fileProgress.value[hex] != null }
        assertEquals(0.3f, files.fileProgress.value[hex]!!, 0.001f)
        assertTrue("сюда ещё ничего не выкладывали", files.saveProgress.value.isEmpty())
    }

    /** Пошли байты — значит, ждать больше нечего (§10.3). */
    @Test
    fun movingBytesClearTheWaitingMark() {
        val s = session(companion = false)
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})
        val files = FilesModel(s) { chats.loadMessages(it) }
        val client = clientModel(s, files, chats)
        client.ensureClientEvents()

        val hex = fileA.toHexString()
        backend.eventFlow.tryEmit(FfiEvent.FileWaitsForChannel(fileA, FfiFileWaitReason.NOWHERE))
        waitUntil("ожидание отмечено") { files.fileWaiting.value[hex] != null }

        backend.eventFlow.tryEmit(FfiEvent.FileProgress(fileA, 1UL, 10UL))
        waitUntil("ожидание снято") { files.fileWaiting.value[hex] == null }
    }

    /** Непрочитанное считается только тому чату, который не открыт. */
    @Test
    fun unreadCountsOnlyForChatsThatAreNotOpen() {
        val s = session(companion = false)
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})
        val files = FilesModel(s) { chats.loadMessages(it) }
        val client = clientModel(s, files, chats)
        client.ensureClientEvents()

        val other = byteArrayOf(7, 7, 7)
        chats.setActiveChat(chatA)

        backend.eventFlow.tryEmit(FfiEvent.MessageReceived(chatA, byteArrayOf(1)))
        backend.eventFlow.tryEmit(FfiEvent.MessageReceived(other, byteArrayOf(2)))

        waitUntil("непрочитанное посчитано") { chats.unreadCounts.value[other.toHexString()] == 1 }
        // Открытый чат прочитан по определению: ноль, а не «одно новое».
        assertEquals(0, chats.unreadCounts.value[chatA.toHexString()] ?: 0)
    }

    /**
     * Выход из аккаунта не оставляет от него ничего.
     *
     * Проверка поведением, а не списком полей: `ModelsHygieneTest` следит,
     * чтобы модель не забыли позвать, а здесь — что позванное и правда
     * стирает. Чужая переписка, мелькнувшая у следующего аккаунта, —
     * худшее, что может сделать этот раздел.
     */
    @Test
    fun logoutLeavesNothingOfThePreviousAccount() {
        val models = chat.ratatosk.android.ui.model.AppModels(app, backend) { "строка:$it" }
        backend.isCompanion = false
        backend.clientImpl = RecordingClient()
        models.client.ensureClientEvents()

        val other = byteArrayOf(7, 7, 7)
        backend.eventFlow.tryEmit(FfiEvent.MessageReceived(other, byteArrayOf(2)))
        backend.eventFlow.tryEmit(FfiEvent.FileProgress(fileA, 3UL, 10UL))
        backend.eventFlow.tryEmit(FfiEvent.FileWaitsForChannel(fileA, FfiFileWaitReason.NOWHERE))
        models.share.shareInto(chatA, "черновик", emptyList())

        waitUntil("состояние набралось") {
            models.chats.unreadCounts.value.isNotEmpty() &&
                models.files.fileProgress.value.isNotEmpty() &&
                models.files.fileWaiting.value.isNotEmpty() &&
                models.share.sharedDraft.value != null
        }

        models.resetAll()

        assertTrue("непрочитанное", models.chats.unreadCounts.value.isEmpty())
        assertTrue("переписка", models.chats.messages.value.isEmpty())
        assertTrue("ход приёма", models.files.fileProgress.value.isEmpty())
        assertTrue("ожидание файлов", models.files.fileWaiting.value.isEmpty())
        assertTrue("контакты", models.contacts.contacts.value.isEmpty())
        assertTrue("группы", models.groups.groups.value.isEmpty())
        assertEquals(null, models.share.sharedDraft.value)
        assertEquals(null, models.session.activeAccountId.value)
        assertEquals(null, models.session.error.value)
        models.close()
    }

    /**
     * Снятое фото доходит до ядра и пропадает с экрана.
     *
     * `set_avatar(null)` — это «лица больше нет», а не ошибка сжатия:
     * `null` тут значение, а не сбой, и перепутать их легко (этап A
     * чинил ровно обратное — случайный `null` стирал прежнее фото).
     */
    /**
     * Две команды подряд доходят до ядра в том порядке, в каком их сделали.
     *
     * Сторож дорожки настроек. Без неё каждая команда уходила своей
     * корутиной на `Dispatchers.IO`, а пул порядок не обещает: эта проверка
     * ловила переворот два раза из двадцати — фото ставили, потом снимали,
     * а в ядре оставалось поставленное. У переключателя ступени то же
     * расходится заметнее: ядро с одним состоянием, галочка с другим.
     *
     * Ожидания между командами здесь нет **нарочно**: именно его отсутствие
     * и проверяется.
     */
    @Test
    fun twoQuickCommandsReachTheCoreInOrder() {
        val s = session(companion = false)
        val groups = GroupsModel(s) {}
        val contacts = ContactsModel(s, groups, loadMessages = {}, openContact = {})

        contacts.setAvatar(byteArrayOf(1, 2, 3))
        contacts.setAvatar(null)

        waitUntil("обе команды ушли") { seen().count { it.startsWith("client.setAvatar") } == 2 }
        assertEquals(listOf("client.setAvatar:3", "client.setAvatar:null"), seen())
    }

    @Test
    fun removingTheOwnPhotoReachesTheCore() {
        val s = session(companion = false)
        val groups = GroupsModel(s) {}
        val contacts = ContactsModel(s, groups, loadMessages = {}, openContact = {})

        contacts.setAvatar(byteArrayOf(1, 2, 3))
        waitUntil("фото поставлено") { contacts.myAvatar.value != null }

        contacts.setAvatar(null)

        waitUntil("фото снято") { contacts.myAvatar.value == null }
        assertEquals(listOf("client.setAvatar:3", "client.setAvatar:null"), seen())
    }

    /** Ядро с записью того, чем открывали аккаунт. */
    private inner class AccountBackend : chat.ratatosk.android.ui.model.Backend by backend {
        override fun createAccount(label: String): org.ratatosk.core.FfiAccount =
            org.ratatosk.core.FfiAccount(byteArrayOf(0xAB.toByte()), label, 0UL)

        override fun openAccount(accountId: ByteArray, pin: String?, deviceKey: ByteArray?, displayName: String) {
            calls += "open:${accountId.toHexString()}:pin=${pin ?: "нет"}:ключ=${deviceKey?.size ?: "нет"}"
        }
    }

    /** Сессия последней собранной модели аккаунтов: в ней видно ошибку. */
    private lateinit var accountsSession: SessionContext

    private fun accountsModel(): chat.ratatosk.android.ui.model.AccountsModel {
        val s = session(companion = false)
        accountsSession = SessionContext(
            app = app,
            scope = scope,
            settings = s.settings,
            core = AccountBackend(),
            secrets = secrets,
            strings = { "строка:$it" },
        )
        return chat.ratatosk.android.ui.model.AccountsModel(accountsSession, onOpened = {}, startSession = {})
    }

    /**
     * Пустой список личностей до ответа реестра не значит «их нет».
     *
     * На этой развилке стоит онбординг, и пустота, принятая за ответ,
     * предлагает человеку с заведённой личностью завести её заново.
     * Проверка ломается, если убрать признак: без него «не спрашивали»
     * и «личностей нет» выглядят одинаково.
     */
    @Test
    fun anEmptyAccountListMeansNothingUntilTheRegistryAnswers() {
        val accounts = accountsModel()

        assertTrue("реестр ещё не спрашивали", !accounts.accountsKnown.value)
        assertTrue("и ответа нет", accounts.availableAccounts.value.isEmpty())

        accounts.refreshAccounts()

        assertTrue("спросили — теперь знаем", accounts.accountsKnown.value)
    }

    /** Реестр с отказом: открыть нечего. */
    private inner class ClosedRegistry : chat.ratatosk.android.ui.model.Backend by backend {
        override fun listAccounts(): List<org.ratatosk.core.FfiAccount> =
            throw IllegalStateException("реестр не открылся")
    }

    /**
     * Отказ реестра тоже заканчивает ожидание.
     *
     * Иначе человек остаётся на заставке навсегда: ответа не будет
     * никогда, а экрана, который сказал бы почему, он не увидит.
     */
    @Test
    fun aRefusingRegistryStillEndsTheWait() {
        val s = session(companion = false)
        val accounts = chat.ratatosk.android.ui.model.AccountsModel(
            SessionContext(
                app = app,
                scope = scope,
                settings = s.settings,
                core = ClosedRegistry(),
                secrets = secrets,
                strings = { "строка:$it" },
            ),
            onOpened = {},
            startSession = {},
        )

        try {
            accounts.refreshAccounts()
            throw AssertionError("реестр должен был отказать")
        } catch (expected: IllegalStateException) {
            // Отказ уходит наверх — там его покажут человеку.
        }

        assertTrue("ждать больше нечего", accounts.accountsKnown.value)
    }

    /**
     * У нового аккаунта почта и Tor выключены.
     *
     * Ядро включает обе ступени с коробки (§5.4). Ящика у только что
     * заведённого аккаунта нет вовсе, а Tor поднимается десятки секунд
     * и держит сеть — человеку, который ещё ничего не выбрал, это
     * достаётся молча. Выбирает он сам, на экране настройки сети.
     */
    @Test
    fun aFreshAccountStartsWithMailAndTorOff() {
        val accounts = accountsModel()

        accounts.initialize("метка", pin = null, displayName = "Имя", bindToDevice = false)

        waitUntil("ступени выключены") {
            seen().contains("client.setTransportEnabled:MAIL:false") &&
                seen().contains("client.setTransportEnabled:ONION:false")
        }
        assertTrue(
            "включать ничего не должны были: ${seen()}",
            seen().none { it.startsWith("client.setTransportEnabled:") && it.endsWith(":true") },
        )
    }

    /**
     * Секрет заводится **до** открытия базы.
     *
     * Наоборот нельзя: база, заведённая ключом, который не удалось
     * сохранить, не откроется больше никогда — ни здесь, ни где-либо ещё.
     */
    @Test
    fun bindingToThePhoneCreatesTheSecretBeforeOpening() {
        val accounts = accountsModel()

        accounts.initialize("метка", pin = null, displayName = "Имя", bindToDevice = true)

        waitUntil("аккаунт открыт") { seen().any { it.startsWith("open:") } }
        assertEquals(listOf("create:ab"), secrets.calls)
        assertTrue(seen().toString(), seen().contains("open:ab:pin=нет:ключ=32"))
    }

    /** Без привязки ядру не передают ничего: база защищена только PIN. */
    @Test
    fun withoutBindingNoSecretIsCreated() {
        val accounts = accountsModel()

        accounts.initialize("метка", pin = "1234", displayName = "Имя", bindToDevice = false)

        waitUntil("аккаунт открыт") { seen().any { it.startsWith("open:") } }
        assertTrue("секрет не нужен: ${secrets.calls}", secrets.calls.isEmpty())
        assertTrue(seen().toString(), seen().contains("open:ab:pin=1234:ключ=нет"))
    }

    /** Телефон без хранилища ключей говорит об этом, а не заводит аккаунт втихую. */
    @Test
    fun withoutKeyStorageBindingFailsLoudly() {
        secrets.isAvailable = false
        val accounts = accountsModel()

        accounts.initialize("метка", pin = null, displayName = "Имя", bindToDevice = true)

        waitUntil("сказано про хранилище") { accountsSession.error.value != null }
        assertTrue("открывать было нечем: ${seen()}", seen().none { it.startsWith("open:") })
    }

    /**
     * Контакты из архива приезжают в открытый аккаунт, а расшифрованный
     * черновик после этого не остаётся на диске.
     *
     * Черновик — это чужая база открытым текстом: он живёт ровно столько,
     * сколько идёт слияние, и удаляется даже если оно не удалось.
     */
    @Test
    fun mergingContactsCleansUpItsScratchDirectory() {
        val s = session(companion = false)
        val backup = chat.ratatosk.android.ui.model.BackupModel(s, onImported = {}, onContactsMerged = {})

        var merged: org.ratatosk.core.FfiMerged? = null
        backup.mergeContacts("/архив.db", org.ratatosk.core.FfiArchiveUnlock.Key("ключ")) { result ->
            merged = result.getOrNull()
        }

        waitUntil("слияние прошло") { merged != null }
        assertEquals(2UL, merged!!.added)
        assertTrue("черновик был каталогом: ${seen()}", seen().any { it.endsWith("черновик=true") })

        val leftovers = app.cacheDir.listFiles()?.filter { it.name.startsWith("merge-") } ?: emptyList()
        assertTrue("черновик остался на диске: $leftovers", leftovers.isEmpty())
    }

    /**
     * Отказ канала показывается словами ядра, а не перечислением.
     *
     * `RatatoskException.Channel` несёт причину значением, и его `message`
     * выглядит как `reason=NO_RIGHT`: показать такое человеку нельзя,
     * а писать свой текст к двенадцати причинам — тем более (§15).
     */
    @Test
    fun aChannelRefusalIsShownInTheCoreOwnWords() {
        val s = session(companion = false)
        val refusal = org.ratatosk.core.RatatoskException.Channel(
            org.ratatosk.core.FfiChannelRefusal.NO_RIGHT,
        )

        assertEquals("отказ:NO_RIGHT", s.errorText(refusal))
        assertTrue(
            "слова причины не должны утечь как есть",
            s.errorText(refusal)?.contains("reason=") != true,
        )
    }

    private fun channelsModel(s: SessionContext) =
        chat.ratatosk.android.ui.model.ChannelsModel(s, refreshGroups = {}, loadMessages = {})

    /**
     * Заявка на впуск доезжает до владельца и ждёт его.
     *
     * §10.4 обещает ожидание: заявка переживает перезапуск и лежит
     * в `channel_requests`, пока владелец не впустит. Поэтому событие —
     * это повод перечитать список, а не сам список.
     */
    @Test
    fun aRequestToJoinReachesTheOwnersList() {
        val s = session(companion = false)
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})
        val files = FilesModel(s) { chats.loadMessages(it) }
        val channels = channelsModel(s)
        val client = clientModel(s, files, chats, channels)
        client.ensureClientEvents()

        backend.eventFlow.tryEmit(FfiEvent.ChannelRequested(chatA, byteArrayOf(5, 5)))

        waitUntil("заявка прочитана") { channels.channelRequests.value[chatA.toHexString()] != null }
        assertEquals("Проситель", channels.channelRequests.value[chatA.toHexString()]!!.single().name)
    }

    /** Впуск доходит до ядра — и только он: отказа в §10.4 нет. */
    @Test
    fun admittingReachesTheCore() {
        val s = session(companion = false)
        val channels = channelsModel(s)

        channels.admitToChannel(chatA, byteArrayOf(5, 5))

        waitUntil("впуск ушёл") { seen().any { it.startsWith("client.admitToChannel") } }
        assertTrue(
            seen().toString(),
            seen().contains("client.admitToChannel:${chatA.toHexString()}:0505"),
        )
    }

    /**
     * Снятие права — это выдача с пустым набором, и срока у неё нет.
     *
     * Список в новой версии представления и есть всё, что действует
     * (§6.2): отдельной команды «снять» не бывает, и придумывать её
     * клиенту нельзя.
     */
    @Test
    fun takingARightAwayIsAGrantOfNothing() {
        val s = session(companion = false)
        val channels = channelsModel(s)

        channels.setChannelRight(
            chatA,
            byteArrayOf(5, 5),
            org.ratatosk.core.FfiChannelRights(write = false, admit = false, evict = false, edit = false),
            0UL,
        )

        waitUntil("снятие ушло") { seen().any { it.startsWith("client.setChannelRight") } }
        assertTrue(seen().toString(), seen().contains("client.setChannelRight:0505:ничего:срок=false"))
    }

    /** Выданное право всегда со сроком: непродлённое истекает само (§6.3). */
    @Test
    fun aGrantedRightAlwaysCarriesATerm() {
        val s = session(companion = false)
        val channels = channelsModel(s)

        channels.setChannelRight(
            chatA,
            byteArrayOf(5, 5),
            org.ratatosk.core.FfiChannelRights(write = true, admit = false, evict = false, edit = false),
            (System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000).toULong(),
        )

        waitUntil("выдача ушла") { seen().any { it.startsWith("client.setChannelRight") } }
        assertTrue(seen().toString(), seen().contains("client.setChannelRight:0505:писать:срок=true"))
    }

    /**
     * Выключить раздачу — не то же, что отписаться (§9.2).
     *
     * `OFF` гасит только отдачу, канал продолжает читаться. Свалив это
     * с отпиской, клиент стёр бы человеку архив там, где он просил всего
     * лишь не раздавать.
     */
    @Test
    fun turningSharingOffIsNotUnsubscribing() {
        val s = session(companion = false)
        val channels = channelsModel(s)

        channels.setSeeding(chatA, org.ratatosk.core.FfiSeeding.OFF)

        waitUntil("раздача выключена") { seen().any { it.startsWith("client.setSeeding") } }
        assertTrue(seen().toString(), seen().contains("client.setSeeding:OFF"))
        assertTrue(
            "отписки здесь быть не должно: ${seen()}",
            seen().none { it.contains("unsubscribe", ignoreCase = true) },
        )
    }

    /** Сужение круга отдачи доходит до ядра как есть (§12). */
    @Test
    fun narrowingWhomWeGiveToReachesTheCore() {
        val s = session(companion = false)
        val channels = channelsModel(s)

        channels.setSharingLevel(chatA, org.ratatosk.core.FfiSharingLevel.CONTACTS)

        waitUntil("сужение ушло") { seen().any { it.startsWith("client.setSharingLevel") } }
        assertTrue(seen().toString(), seen().contains("client.setSharingLevel:CONTACTS"))
    }

    /**
     * Просьба о более ранней истории и ответ «глубже ничего нет» (§7.4).
     *
     * Вступление в канал историю не тянет: лента начинается с первого
     * живого слова, а более раннее — по просьбе. У команды нет ответа,
     * поэтому полоску снимает событие `ChannelHistoryEnd` — и только оно.
     */
    @Test
    fun askingForOlderHistoryEndsOnTheCoreWord() {
        val s = session(companion = false)
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})
        val files = FilesModel(s) { chats.loadMessages(it) }
        val channels = channelsModel(s)
        val client = clientModel(s, files, chats, channels)
        client.ensureClientEvents()

        channels.pullOlderHistory(chatA)

        waitUntil("просьба ушла") { seen().any { it.startsWith("client.pullOlderHistory") } }
        assertEquals(true, channels.historyPulling.value[chatA.toHexString()])

        backend.eventFlow.tryEmit(FfiEvent.ChannelHistoryEnd(chatA))

        waitUntil("полоска снята") { channels.historyPulling.value[chatA.toHexString()] != true }
        assertEquals(true, channels.historyEnded.value[chatA.toHexString()])
    }

    private fun message(id: Byte, wallMs: ULong): FfiMessage = FfiMessage(
        msgId = byteArrayOf(id),
        body = "x",
        mine = false,
        author = null,
        authorIk = null,
        wallMs = wallMs,
        status = null,
        editedAtMs = null,
        forwarded = false,
        reactions = emptyList(),
        files = emptyList(),
        replyTo = null,
        sharedContact = null,
        inTheChannel = null,
    )

    /**
     * Листание назад дописывает окно сверху, а не заменяет список,
     * и не повторяет уже показанное.
     *
     * Окна могут наложиться: ядро отдаёт страницу перед якорем, а он
     * сам мог попасть в неё же. Повтор человек увидел бы сразу — одно
     * и то же сообщение дважды.
     */
    @Test
    fun olderMessagesAreAddedOnTopWithoutRepeats() {
        val s = session(companion = false)
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})
        val hex = chatA.toHexString()

        currentPage = listOf(message(3, 300UL))
        chats.loadMessages(chatA)
        waitUntil("окно загружено") { chats.messages.value[hex]?.isNotEmpty() == true }

        // В ответе — две старых и та же, что уже показана.
        olderPage = listOf(message(1, 100UL), message(2, 200UL), message(3, 300UL))
        chats.loadOlderMessages(chatA)

        waitUntil("раннее дописано") { (chats.messages.value[hex]?.size ?: 0) == 3 }
        assertEquals(
            listOf<Byte>(1, 2, 3),
            chats.messages.value[hex]!!.map { it.msgId.first() },
        )
        assertTrue(seen().toString(), seen().any { it.startsWith("client.messagesBefore:03:") })
    }

    /** Пустой ответ означает начало переписки, а не «спросить снова». */
    @Test
    fun anEmptyPageMeansTheBeginning() {
        val s = session(companion = false)
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})
        val hex = chatA.toHexString()

        currentPage = listOf(message(3, 300UL))
        chats.loadMessages(chatA)
        waitUntil("окно загружено") { chats.messages.value[hex]?.isNotEmpty() == true }

        olderPage = emptyList()
        chats.loadOlderMessages(chatA)

        waitUntil("начало отмечено") { hex in chats.historyAtStart.value }
        val asked = seen().count { it.startsWith("client.messagesBefore") }
        chats.loadOlderMessages(chatA)
        assertEquals("у начала переписки просить нечего", asked, seen().count { it.startsWith("client.messagesBefore") })
    }

    /** Предпросмотр отвечает событием, и из него видна настоящая порода. */
    @Test
    fun aPreviewTellsTheRealKind() {
        val s = session(companion = false)
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})
        val files = FilesModel(s) { chats.loadMessages(it) }
        val channels = channelsModel(s)
        val client = clientModel(s, files, chats, channels)
        client.ensureClientEvents()

        channels.previewChannel("ratatosk:v0:channel:AAAA")
        waitUntil("спросили у владельца") { seen().any { it.startsWith("client.previewChannel") } }

        backend.eventFlow.tryEmit(
            FfiEvent.ChannelPreviewed(chatA, "Канал Пети", true, 7UL, 12u)
        )

        waitUntil("ответ разобран") { channels.channelPreview.value != null }
        val preview = channels.channelPreview.value!!
        assertEquals("Канал Пети", preview.title)
        assertEquals(true, preview.open)
        assertEquals(12u, preview.powBits)
    }

    /**
     * Опоздавший ответ на предпросмотр не всплывает в следующем окне.
     *
     * Человек посмотрел канал, передумал и закрыл окно; владелец ответил
     * через минуту. Без этого ответ ложился в состояние и встречал
     * человека в следующий раз — с чужой ссылкой и чужим названием.
     */
    @Test
    fun aLatePreviewAnswerIsDropped() {
        val s = session(companion = false)
        val chats = ChatsModel(s, previewFor = { null }, onChatOpened = {})
        val files = FilesModel(s) { chats.loadMessages(it) }
        val channels = channelsModel(s)
        val client = clientModel(s, files, chats, channels)
        client.ensureClientEvents()

        channels.previewChannel("ratatosk:v0:channel:AAAA")
        waitUntil("спросили") { seen().any { it.startsWith("client.previewChannel") } }

        // Окно закрыли, не дождавшись.
        channels.clearChannelPreview()

        backend.eventFlow.tryEmit(
            FfiEvent.ChannelPreviewed(chatA, "Поздний ответ", true, 1UL, 0u)
        )

        Thread.sleep(150)
        assertEquals(null, channels.channelPreview.value)
    }

    /**
     * Выбор по уведомлениям уходит в ядро и возвращается оттуда же.
     *
     * Хранить его у себя нельзя: экран настроек, полоска в списке
     * и решение «показывать ли шторку» обязаны читать одно и то же,
     * а служба живёт отдельно от моделей и в их память не смотрит.
     */
    @Test
    fun mutingAChatGoesToTheCoreAndComesBack() {
        val s = session(companion = false)
        val notify = chat.ratatosk.android.ui.model.NotifyModel(s)

        notify.setChatNotify(chatA, silent = true, untilMs = 1_700_000_000_000UL)
        // Ждём не команду, а ответ: состояние ложится уже после записи вызова.
        waitUntil("ответ ядра") { notify.chatNotify.value.containsKey(chatA.toHexString()) }

        assertTrue(seen().contains("client.setChatNotify:${chatA.toHexString()}:молчать=true:срок=true"))
        val chosen = notify.chatNotify.value[chatA.toHexString()]!!
        assertTrue(chosen.silent)
        assertEquals(false, chosen.speaksNow)
    }

    /**
     * Истёкший срок не стирает выбора, но говорить мы снова начинаем.
     *
     * `speaks_now` отличается от `!silent` ровно этим случаем — самым
     * частым: «замолчать до утра» ставят чаще всего, а снять забывают.
     * Считает срок ядро, и клиент его не пересчитывает.
     */
    @Test
    fun anExpiredMuteSpeaksAgainWithoutForgettingTheChoice() {
        val s = session(companion = false)
        notifyRecord = org.ratatosk.core.FfiNotify(
            silent = true,
            untilMs = 1_600_000_000_000UL,
            speaksNow = true,
        )
        val notify = chat.ratatosk.android.ui.model.NotifyModel(s)

        notify.loadChatNotify(chatA)
        waitUntil("ответ ядра") { notify.chatNotify.value.containsKey(chatA.toHexString()) }

        val chosen = notify.chatNotify.value[chatA.toHexString()]!!
        assertTrue("выбор человека остаётся виден", chosen.silent)
        assertTrue("срок кончился — говорим", chosen.speaksNow)
    }

    /**
     * У второго экрана настройки нет вовсе.
     *
     * По сети она не ездит (§14), и у компаньона такой команды в ядре
     * нет: ушедшая туда бросила бы исключение, которое модель проглотит,
     * — снаружи это «кнопка не работает» без единого слова о причине.
     */
    @Test
    fun theSecondScreenHasNoSuchSetting() {
        val s = session(companion = true)
        val notify = chat.ratatosk.android.ui.model.NotifyModel(s)

        notify.setChatNotify(chatA, silent = true, untilMs = 0UL)
        notify.loadChatNotify(chatA)

        Thread.sleep(100)
        assertTrue("во второй экран команда не уходит: ${seen()}", seen().isEmpty())
        assertEquals(emptyMap<String, chat.ratatosk.android.ui.model.ChatNotify>(), notify.chatNotify.value)
    }
}
