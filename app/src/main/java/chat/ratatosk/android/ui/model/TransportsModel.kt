package chat.ratatosk.android.ui.model

import chat.ratatosk.android.R
import chat.ratatosk.android.util.hexToByteArray
import chat.ratatosk.android.util.toHexString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ratatosk.core.FfiMailAccount
import org.ratatosk.core.FfiMailStatus
import org.ratatosk.core.FfiNostrRelay
import org.ratatosk.core.FfiTorStatus
import org.ratatosk.core.FfiTransport
import org.ratatosk.core.FfiYggMode
import org.ratatosk.core.FfiYggPeer

/**
 * Поход за публичным списком пиров меша (0.2.7) — то, что видит экран.
 *
 * Отказ здесь **ветка, а не текст**: у каждой причины своё действие
 * человека, и экран обязан предложить именно его. Текст к причине
 * приносится рядом, чтобы показать его без второго обращения к ядру.
 */
sealed interface PeerListStep {
    /** Ещё не ходили. */
    data object Idle : PeerListStep

    /**
     * Идём, и это не быстро.
     *
     * Tor поход не требует: он идёт через него, когда тот поднят,
     * и прямо — когда нет (0.2.7).
     */
    data object Going : PeerListStep

    /**
     * Принесли.
     *
     * Порядок **тот, что у источника**: узлы там сгруппированы по
     * владельцам, и перемешав их, экран лишил бы человека возможности
     * выбрать двух разных операторов.
     */
    data class Brought(val items: List<String>) : PeerListStep

    /** Отказ: причина для ветки, текст для человека. */
    data class Refused(
        val reason: org.ratatosk.core.FfiPeerListRefusal,
        val text: String,
    ) : PeerListStep
}

/**
 * Поход за публичным перечнем chatmail-серверов (0.5) — то, что видит экран.
 *
 * Отдельно от [PeerListStep], и не ради единообразия: причин здесь три,
 * а не пять, и приносится не список строк, а серверы с чужими словами
 * о них. Общее одно — отказ остаётся **веткой**: у каждой причины своё
 * продолжение, и текст к ней пишет ядро.
 */
sealed interface MailServerStep {
    /** Ещё не ходили. */
    data object Idle : MailServerStep

    /** Идём. Вызов блокирующий, до сорока пяти секунд (FFI.md). */
    data object Going : MailServerStep

    /**
     * Принесли.
     *
     * Порядок **тот, что у источника**, и перебирать его нельзя: перечень
     * ведут авторы chatmail, и всякая наша сортировка — хоть по имени,
     * хоть по длине пояснения — становится нашим советом.
     *
     * **Это ещё не настройка.** Сервер видит, какие адреса переписываются
     * между собой и когда (§14), и ящик заводится отдельной командой,
     * когда человек выбрал сервер сам.
     */
    data class Brought(val servers: List<org.ratatosk.core.FfiMailServer>) : MailServerStep

    /** Отказ: причина для ветки, текст для человека. */
    data class Refused(
        val reason: org.ratatosk.core.FfiMailServerListRefusal,
        val text: String,
    ) : MailServerStep
}

/**
 * Ступени доставки: локальная сеть, Tor, почта, Yggdrasil, Nostr, Bluetooth.
 *
 * Всё это — возможности полного клиента: у второго экрана своих ступеней нет,
 * команды в этом режиме молча ничего не делают.
 */
interface TransportsApi {
    val transportsEnabled: StateFlow<Map<FfiTransport, Boolean>>
    val transportsReady: StateFlow<Map<FfiTransport, Boolean>>
    val torStatus: StateFlow<FfiTorStatus?>
    val mailStatus: StateFlow<FfiMailStatus?>
    val mailAccount: StateFlow<FfiMailAccount?>
    val yggMode: StateFlow<FfiYggMode>
    val yggKey: StateFlow<String?>
    val yggAddress: StateFlow<String?>
    val yggPeers: StateFlow<List<String>>
    val yggPeersAlive: StateFlow<List<FfiYggPeer>?>

    /**
     * Искать ли соседей мультикастом (0.2.7) — **выбор человека**,
     * а не «работает ли»: вместе со ступенью локальной сети поиск
     * не живёт, и тогда экран говорит это отдельной строкой.
     */
    val yggMulticast: StateFlow<Boolean>

    /**
     * Бывает ли поиск соседей на этом устройстве вообще (0.2.7).
     *
     * `false` — выбора нет, и переключатель рисовать нельзя: включённый
     * и ничего не делающий, он сказал бы человеку, что меш настроен,
     * и тот перестал бы называть пиров. Вместо переключателя — слова
     * ядра [getYggMulticastUnsupported]. На Android ядро отвечает
     * именно так.
     */
    val yggMulticastSupported: StateFlow<Boolean>

    /** Области публичного списка — имена каталогов источника, не узлы. */
    val yggPeerRegions: StateFlow<List<String>>

    /** Перечень стран области: поход **необязательный**, отказ — норма. */
    val yggPeerCountries: StateFlow<PeerListStep>

    /** Принесённый список. Это ещё **не** настройка: выбирает человек. */
    val yggPeerList: StateFlow<PeerListStep>
    val btHasRadio: StateFlow<Boolean>
    val nostrRelays: StateFlow<List<String>>
    val nostrRelaysAlive: StateFlow<List<FfiNostrRelay>?>
    val nostrNpub: StateFlow<String?>
    val nostrDirect: StateFlow<Boolean>
    val nostrAdvertisedRelays: StateFlow<List<String>>

    /** Включена ли ступень — отдельными признаками, как их спрашивают экраны. */
    val lanEnabled: StateFlow<Boolean>
    val torEnabled: StateFlow<Boolean>
    val mailEnabled: StateFlow<Boolean>
    val yggEnabled: StateFlow<Boolean>
    val btEnabled: StateFlow<Boolean>
    val nostrEnabled: StateFlow<Boolean>

    fun refreshTransportStatus()
    /** Пробует вручить ядру радио — звать после выдачи разрешений. */
    fun handBtRadio()
    /** Включён ли сам адаптер Bluetooth. */
    fun btAdapterEnabled(): Boolean
    /** Каких разрешений не хватает Bluetooth. */
    fun btMissingPermissions(): List<String>

    /**
     * Пределы отдачи (§9.2): сколько блоков в минуту одному и всем вместе.
     *
     * Числа лежат в ядре на диске и переживают перезапуск: сервера нет,
     * значит ограничителя частоты нет ни у кого, кроме нас самих.
     */
    val givingLimits: StateFlow<org.ratatosk.core.FfiGivingLimits?>
    fun refreshGivingLimits()
    fun setGivingLimits(perPeer: UInt, total: UInt)
    fun setTransportEnabled(transport: FfiTransport, enabled: Boolean)
    fun setMailAccount(address: String, password: String, imapHost: String, imapPort: Int, smtpHost: String, smtpPort: Int, viaTor: Boolean)
    fun createMailAccount(serverUrl: String, viaTor: Boolean)
    fun clearMailAccount()

    /**
     * Принесённый перечень chatmail-серверов. **Не настройка**: ящик
     * заводит [createMailAccount] по выбранному человеком.
     */
    val mailServers: StateFlow<MailServerStep>

    /**
     * Сходить за перечнем серверов (0.5).
     *
     * Цену похода ([mailServerSourceNotice]) экран обязан показать
     * **до** этого вызова: адрес источника лежит в сборке, и он увидит,
     * что с этого адреса ищут сервер.
     */
    fun fetchMailServers()

    /** Окно закрыли: принесённое забываем, настройкой оно не стало. */
    fun forgetMailServers()

    /** Цена похода за перечнем — слова ядра; показать до нажатия. */
    fun mailServerSourceNotice(): String
    fun setLanEnabled(enabled: Boolean)
    fun setTorEnabled(enabled: Boolean)
    fun setYggEnabled(enabled: Boolean)
    fun setYggMode(mode: FfiYggMode)
    fun setYggKey(hex: String)
    fun setYggPeers(peers: List<String>)
    fun setYggMulticast(on: Boolean)

    /** Спросить, какие страны есть в области. Отказ — обычное дело. */
    fun fetchYggPeerCountries(region: String)

    /** Принести список названной страны. Включать принесённое — отдельно. */
    fun fetchYggPeerList(region: String, country: String)

    /** Окно закрыли: принесённое забываем, настройкой оно не стало. */
    fun forgetYggPeerList()
    fun setNostrRelays(relays: List<String>)
    fun setNostrDirect(enabled: Boolean)
    /** Тексты ядра — их показывают **до** переключения, а не после. */
    fun getNostrWarning(): String
    fun getNostrDirectWarning(): String
    fun getNostrNoFilesNotice(): String

    /** Чем платят за поиск соседей — показать **до** включения. */
    fun getYggMulticastNotice(): String

    /** Почему включённый поиск молчит — показать рядом с включённым. */
    fun getYggMulticastNeedsLanOff(): String

    /** Почему выбора нет вовсе — показать **вместо** переключателя. */
    fun getYggMulticastUnsupported(): String
}

class TransportsModel(private val session: SessionContext) : TransportsApi {
    private val _transportsEnabled = MutableStateFlow<Map<FfiTransport, Boolean>>(emptyMap())
    override val transportsEnabled = _transportsEnabled.asStateFlow()
    private val _transportsReady = MutableStateFlow<Map<FfiTransport, Boolean>>(emptyMap())
    override val transportsReady = _transportsReady.asStateFlow()
    private val _torStatus = MutableStateFlow<FfiTorStatus?>(null)
    override val torStatus = _torStatus.asStateFlow()
    private val _mailStatus = MutableStateFlow<FfiMailStatus?>(null)
    override val mailStatus = _mailStatus.asStateFlow()
    private val _mailAccount = MutableStateFlow<FfiMailAccount?>(null)
    override val mailAccount = _mailAccount.asStateFlow()
    private val _yggMode = MutableStateFlow(FfiYggMode.OFF)
    override val yggMode = _yggMode.asStateFlow()
    private val _yggKey = MutableStateFlow<String?>(null)
    override val yggKey = _yggKey.asStateFlow()
    private val _yggAddress = MutableStateFlow<String?>(null)
    override val yggAddress = _yggAddress.asStateFlow()
    private val _yggPeers = MutableStateFlow<List<String>>(emptyList())
    override val yggPeers = _yggPeers.asStateFlow()
    private val _yggPeersAlive = MutableStateFlow<List<org.ratatosk.core.FfiYggPeer>?>(null)
    override val yggPeersAlive = _yggPeersAlive.asStateFlow()
    private val _yggMulticast = MutableStateFlow(false)
    override val yggMulticast = _yggMulticast.asStateFlow()
    // Пока ядро не спросили, считаем, что выбора нет: рисовать
    // переключатель, которого может не быть, хуже, чем не нарисовать.
    private val _yggMulticastSupported = MutableStateFlow(false)
    override val yggMulticastSupported = _yggMulticastSupported.asStateFlow()
    private val _yggPeerRegions = MutableStateFlow<List<String>>(emptyList())
    override val yggPeerRegions = _yggPeerRegions.asStateFlow()
    private val _yggPeerCountries = MutableStateFlow<PeerListStep>(PeerListStep.Idle)
    override val yggPeerCountries = _yggPeerCountries.asStateFlow()
    private val _yggPeerList = MutableStateFlow<PeerListStep>(PeerListStep.Idle)
    override val yggPeerList = _yggPeerList.asStateFlow()
    private val _mailServers = MutableStateFlow<MailServerStep>(MailServerStep.Idle)
    override val mailServers = _mailServers.asStateFlow()

    /**
     * Идущие походы, по одному на каждый.
     *
     * Нужны, чтобы ответ на прошлую просьбу не лёг поверх новой: вызов
     * ядра блокирующий и длится до сорока пяти секунд, а человек за это
     * время успевает нажать другую область. Отменённая задача своего
     * ответа уже не покажет — сам поход в ядре этим не прерывается,
     * но и показывать его некуда.
     */
    private var countriesJob: kotlinx.coroutines.Job? = null
    private var peerListJob: kotlinx.coroutines.Job? = null
    private var mailServersJob: kotlinx.coroutines.Job? = null
    private val _btHasRadio = MutableStateFlow(false)
    override val btHasRadio = _btHasRadio.asStateFlow()
    private val _nostrRelays = MutableStateFlow<List<String>>(emptyList())
    override val nostrRelays = _nostrRelays.asStateFlow()
    private val _nostrRelaysAlive = MutableStateFlow<List<org.ratatosk.core.FfiNostrRelay>?>(null)
    override val nostrRelaysAlive = _nostrRelaysAlive.asStateFlow()
    private val _nostrNpub = MutableStateFlow<String?>(null)
    override val nostrNpub = _nostrNpub.asStateFlow()
    private val _nostrDirect = MutableStateFlow(false)
    override val nostrDirect = _nostrDirect.asStateFlow()
    private val _nostrAdvertisedRelays = MutableStateFlow<List<String>>(emptyList())
    override val nostrAdvertisedRelays = _nostrAdvertisedRelays.asStateFlow()

    private fun enabledFlow(transport: FfiTransport): StateFlow<Boolean> =
        _transportsEnabled
            .map { it[transport] ?: false }
            .stateIn(session.scope, SharingStarted.WhileSubscribed(5000), false)

    override val lanEnabled = enabledFlow(FfiTransport.LAN)
    override val torEnabled = enabledFlow(FfiTransport.ONION)
    override val mailEnabled = enabledFlow(FfiTransport.MAIL)
    override val yggEnabled = enabledFlow(FfiTransport.YGG)
    override val btEnabled = enabledFlow(FfiTransport.BT)
    override val nostrEnabled = enabledFlow(FfiTransport.NOSTR)

    /**
     * Разрешения спрашивает экран: из модели системный запрос не показать,
     * для него нужна Activity.
     */
    override fun handBtRadio() {
        session.scope.launch(Dispatchers.IO) {
            session.core.ensureBtRadio(session.app)
            val has = session.core.hasBtRadio()
            withContext(Dispatchers.Main) { onBtRadio(has) }
        }
    }

    /**
     * Нужно, чтобы отличить «радио есть, но эфир выключен человеком»
     * от «радио есть, а ступень всё равно не поднялась». Причину ядро
     * словами наружу не отдаёт — оно пишет её в журнал, — но обе
     * возможные причины приложение знает про себя само.
     */
    override fun btAdapterEnabled(): Boolean = try {
        val manager = session.app
            .getSystemService(android.content.Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        manager?.adapter?.isEnabled == true
    } catch (t: Throwable) {
        false
    }

    override fun btMissingPermissions(): List<String> =
        org.ratatosk.bt.BtRadio.Permissions.missing(session.app)

    private val _givingLimits = MutableStateFlow<org.ratatosk.core.FfiGivingLimits?>(null)
    override val givingLimits = _givingLimits.asStateFlow()

    override fun refreshGivingLimits() {
        if (session.isCompanion) return
        session.scope.launch(Dispatchers.IO) {
            try {
                val limits = session.core.client().givingLimits()
                withContext(Dispatchers.Main) { _givingLimits.value = limits }
            } catch (e: Exception) {
                android.util.Log.w("RatatoskVM", "Failed to read giving limits", e)
            }
        }
    }

    override fun setGivingLimits(perPeer: UInt, total: UInt) {
        session.setting("Failed to set giving limits", R.string.giving_limits_failed) {
            session.core.client().setGivingLimits(
                org.ratatosk.core.FfiGivingLimits(perPeer = perPeer, total = total)
            )
            refreshGivingLimits()
        }
    }

    override fun refreshTransportStatus() {
        if (session.isCompanion) return
        session.scope.launch(Dispatchers.IO) {
            try {
                val client = session.core.client()
                val en = FfiTransport.values().associateWith { client.transportEnabled(it) }
                val re = FfiTransport.values().associateWith { client.transportReady(it) }
                val ts = client.torStatus()
                val ms = client.mailStatus()
                val ma = client.mailAccount()
                val ym = client.yggMode()
                val ykBytes = client.yggKey()
                val ykHex = if (ykBytes.isNotEmpty()) ykBytes.toHexString() else null
                val ya = if (ykBytes.isNotEmpty()) org.ratatosk.core.yggAddress(ykBytes) else null
                val yp = client.yggPeers()
                val ypa = try { client.yggPeersAlive() } catch (e: Exception) { null }
                val ymc = try { client.yggMulticast() } catch (e: Exception) { false }
                val yms = try { client.yggMulticastSupported() } catch (e: Exception) { false }
                val ypr = try { client.yggPeerRegions() } catch (e: Exception) { emptyList() }
                val btRadio = session.core.hasBtRadio()
                val nr = try { client.nostrRelays() } catch (e: Exception) { emptyList() }
                val nra = try { client.nostrRelaysAlive() } catch (e: Exception) { null }
                val npub = try { client.nostrNpub() } catch (e: Exception) { "" }
                val nd = try { client.nostrDirect() } catch (e: Exception) { false }
                val nar = try { client.nostrAdvertisedRelays() } catch (e: Exception) { emptyList() }
                
                withContext(Dispatchers.Main) {
                    _transportsEnabled.value = en
                    _transportsReady.value = re
                    _torStatus.value = ts
                    _mailStatus.value = ms
                    _mailAccount.value = ma
                    _yggMode.value = ym
                    _yggKey.value = ykHex
                    _yggAddress.value = ya
                    _yggPeers.value = yp
                    _yggPeersAlive.value = ypa
                    _yggMulticast.value = ymc
                    _yggMulticastSupported.value = yms
                    _yggPeerRegions.value = ypr
                    _btHasRadio.value = btRadio
                    _nostrRelays.value = nr
                    _nostrRelaysAlive.value = nra
                    _nostrNpub.value = if (npub.isNotBlank()) npub else null
                    _nostrDirect.value = nd
                    _nostrAdvertisedRelays.value = nar
                }
            } catch (e: Exception) {
                android.util.Log.e("RatatoskVM", "Failed to refresh transport status", e)
            }
        }
    }

    override fun setTransportEnabled(transport: FfiTransport, enabled: Boolean) {
        session.scope.launch(session.settingsLane) {
            try {
                val client = session.core.client()
                client.setTransportEnabled(transport, enabled)
                client.networkChanged()
                refreshTransportStatus()
            } catch (e: Exception) {
                android.util.Log.w("RatatoskVM", "Failed to toggle transport", e)
                withContext(Dispatchers.Main) {
                    session._error.value = e.message?.takeIf { it.isNotBlank() }
                        ?: session.string(R.string.error_transport_switch_failed)
                }
            }
        }
    }

    override fun setMailAccount(address: String, password: String, imapHost: String, imapPort: Int, smtpHost: String, smtpPort: Int, viaTor: Boolean) {
        session.scope.launch(Dispatchers.IO) {
            try {
                session.core.client().setMailAccount(address, password, imapHost, imapPort.toUShort(), smtpHost, smtpPort.toUShort(), viaTor)
                refreshTransportStatus()
            } catch (e: Exception) {
                android.util.Log.w("RatatoskVM", "Failed to set mail account", e)
                withContext(Dispatchers.Main) {
                    session._error.value = e.message?.takeIf { it.isNotBlank() }
                        ?: session.string(R.string.error_mail_setup_failed)
                }
            }
        }
    }

    override fun createMailAccount(url: String, viaTor: Boolean) {
        session.scope.launch(Dispatchers.IO) {
            try {
                session.core.client().createMailAccount(url, viaTor)
            } catch (e: Exception) {
                android.util.Log.w("RatatoskVM", "Failed to create mail account", e)
                withContext(Dispatchers.Main) {
                    session._error.value = e.message?.takeIf { it.isNotBlank() }
                        ?: session.string(R.string.error_mail_register_failed)
                }
            }
        }
    }

    /**
     * Приносит публичный перечень chatmail-серверов (0.5).
     *
     * **Это не настройка, и выбора за человека здесь нет.** Серверов
     * в сборке нет и не будет: сервер видит, какие адреса переписываются
     * между собой и когда (§14). Перечень приносится, человек смотрит
     * и выбирает, а ящик заводит отдельный [createMailAccount] по ссылке
     * выбранного.
     *
     * Порядок источника сохраняется. Отсортировать его — значит посоветовать
     * первый, а советовать нам нечего: серверы **не проверены**, и жив ли
     * сервер, покажет сама регистрация.
     *
     * Поход идёт на пуле, а не дорожкой настроек: вызов блокирующий, до
     * сорока пяти секунд, и очередь настроек встала бы на всё это время.
     * Настройкой он при этом ничего не делает — писать в ядро тут нечего.
     */
    override fun fetchMailServers() {
        if (session.isCompanion) return
        mailServersJob?.cancel()
        _mailServers.value = MailServerStep.Going
        mailServersJob = session.scope.launch(Dispatchers.IO) {
            val step = mailServerStep()
            withContext(Dispatchers.Main) { _mailServers.value = step }
        }
    }

    /** Один заход за перечнем: принесли, отказали или сорвалось иначе. */
    private suspend fun mailServerStep(): MailServerStep = try {
        val brought = session.core.client().fetchMailServers()
        if (brought.isEmpty()) {
            // Пустой ответ — тот же случай, что и `FormatChanged`: ответ
            // пришёл, а серверов в нём нет. Текст берём у ядра, а не
            // пишем свой: он уже говорит об этом ровно теми словами
            // и советует назвать сервер самому.
            refusedMailServers(org.ratatosk.core.FfiMailServerListRefusal.FORMAT_CHANGED)
        } else {
            MailServerStep.Brought(brought)
        }
    } catch (e: org.ratatosk.core.RatatoskException.MailServerList) {
        refusedMailServers(e.reason)
    } catch (e: kotlinx.coroutines.CancellationException) {
        // Окно закрыли, пока шёл поход: это не сбой, и показывать ответ
        // уже некуда.
        throw e
    } catch (e: Exception) {
        android.util.Log.w("RatatoskVM", "Failed to fetch the chatmail server list", e)
        val text = session.errorText(e, R.string.error_mail_servers_failed)
        withContext(Dispatchers.Main) { session._error.value = text }
        MailServerStep.Idle
    }

    /** Отказ с текстом ядра: своего здесь писать нельзя. */
    private fun refusedMailServers(
        reason: org.ratatosk.core.FfiMailServerListRefusal,
    ): MailServerStep =
        MailServerStep.Refused(reason, session.core.mailServerListRefusalText(reason))

    override fun forgetMailServers() {
        mailServersJob?.cancel()
        _mailServers.value = MailServerStep.Idle
    }

    override fun mailServerSourceNotice(): String = session.core.mailServerSourceNotice()

    override fun clearMailAccount() {
        session.scope.launch(session.settingsLane) {
            try {
                session.core.client().clearMailAccount()
                refreshTransportStatus()
            } catch (e: Exception) {
                android.util.Log.e("RatatoskVM", "Failed to clear mail account", e)
            }
        }
    }

    override fun setLanEnabled(enabled: Boolean) {
        setTransportEnabled(FfiTransport.LAN, enabled)
    }

    override fun setTorEnabled(enabled: Boolean) {
        setTransportEnabled(FfiTransport.ONION, enabled)
    }

    override fun setYggEnabled(enabled: Boolean) {
        setTransportEnabled(FfiTransport.YGG, enabled)
    }

    override fun setYggMode(mode: FfiYggMode) {
        if (session.isCompanion) return
        session.scope.launch(session.settingsLane) {
            try {
                val client = session.core.client()
                client.setYggMode(mode)
                client.setTransportEnabled(FfiTransport.YGG, mode != FfiYggMode.OFF)
                client.networkChanged()
                refreshTransportStatus()
            } catch (e: Exception) {
                android.util.Log.w("RatatoskVM", "Failed to set Yggdrasil mode", e)
                withContext(Dispatchers.Main) {
                    session._error.value = e.message?.takeIf { it.isNotBlank() }
                        ?: session.string(R.string.error_ygg_settings_failed)
                }
            }
        }
    }

    override fun setYggKey(keyHex: String) {
        if (session.isCompanion) return
        session.scope.launch(session.settingsLane) {
            try {
                val clean = keyHex.trim().replace(" ", "").replace(":", "")
                val bytes = if (clean.isEmpty()) byteArrayOf() else clean.hexToByteArray()
                val client = session.core.client()
                client.setYggKey(bytes)
                client.networkChanged()
                refreshTransportStatus()
            } catch (e: Exception) {
                android.util.Log.w("RatatoskVM", "Failed to set Yggdrasil key", e)
                withContext(Dispatchers.Main) {
                    session._error.value = e.message?.takeIf { it.isNotBlank() }
                        ?: session.string(R.string.error_ygg_key_invalid)
                }
            }
        }
    }

    override fun setYggPeers(peers: List<String>) {
        if (session.isCompanion) return
        session.scope.launch(session.settingsLane) {
            try {
                val cleanedPeers = peers.map { it.trim() }.filter { it.isNotEmpty() }
                val client = session.core.client()
                client.setYggPeers(cleanedPeers)
                client.networkChanged()
                refreshTransportStatus()
            } catch (e: Exception) {
                android.util.Log.w("RatatoskVM", "Failed to set Yggdrasil peers", e)
                withContext(Dispatchers.Main) {
                    session._error.value = e.message?.takeIf { it.isNotBlank() }
                        ?: session.string(R.string.error_ygg_settings_failed)
                }
            }
        }
    }

    /**
     * Включает или выключает поиск соседей мультикастом (0.2.7).
     *
     * Текст [getYggMulticastNotice] экран показывает **до** этого вызова:
     * найденный сосед становится пиром и видит источник и адресата
     * пакетов в меше — ровно как публичный узел.
     *
     * `networkChanged` здесь не зовётся: это настройка узла меша, а не
     * смена сети под ним. Ядро само приводит узел в соответствие.
     */
    override fun setYggMulticast(on: Boolean) {
        if (session.isCompanion) return
        session.setting("Failed to set Yggdrasil multicast", R.string.error_ygg_settings_failed) {
            session.core.client().setYggMulticast(on)
            refreshTransportStatus()
        }
    }

    /**
     * Какие страны есть в области — **необязательный** поход (0.2.7).
     *
     * У чужого API предел шестьдесят запросов в час на адрес, а когда
     * поход идёт через Tor, адрес выхода общий на многих: отказ здесь
     * обычное дело и походу за самим списком он не мешает. Поэтому отказ не уходит в общую
     * полосу ошибок — он остаётся в этом окне, рядом с полем, куда
     * страну можно назвать руками.
     */
    override fun fetchYggPeerCountries(region: String) {
        if (session.isCompanion) return
        countriesJob?.cancel()
        _yggPeerCountries.value = PeerListStep.Going
        countriesJob = session.scope.launch(Dispatchers.IO) {
            val step = step("Failed to fetch mesh peer countries") {
                session.core.client().yggPeerCountries(region)
            }
            withContext(Dispatchers.Main) { _yggPeerCountries.value = step }
        }
    }

    /**
     * Приносит публичный список пиров названной страны (0.2.7).
     *
     * **Это не настройка.** Принесённое человек смотрит и выбирает,
     * а выбранное уезжает в ядро отдельным [setYggPeers] — выбрать
     * за него нельзя: пир видит источник и адресата его пакетов.
     */
    override fun fetchYggPeerList(region: String, country: String) {
        if (session.isCompanion) return
        peerListJob?.cancel()
        _yggPeerList.value = PeerListStep.Going
        peerListJob = session.scope.launch(Dispatchers.IO) {
            val step = step("Failed to fetch the public mesh peer list") {
                session.core.client().fetchYggPeers(region, country)
            }
            withContext(Dispatchers.Main) { _yggPeerList.value = step }
        }
    }

    override fun forgetYggPeerList() {
        countriesJob?.cancel()
        peerListJob?.cancel()
        _yggPeerCountries.value = PeerListStep.Idle
        _yggPeerList.value = PeerListStep.Idle
    }

    /**
     * Общее у двух походов: принесли, отказали или сорвалось иначе.
     *
     * Отказ ядра отделён от прочих сбоев затем, что у него есть причина,
     * с которой человеку есть что делать. Всё прочее — не отказ: записать
     * его отказом значило бы советовать «попробуйте позже» там, где ждать
     * нечего. Такое уходит в общую полосу ошибок, а окно возвращается
     * к началу.
     */
    private suspend fun step(label: String, fetch: () -> List<String>): PeerListStep = try {
        PeerListStep.Brought(fetch())
    } catch (e: org.ratatosk.core.RatatoskException.PeerList) {
        PeerListStep.Refused(e.reason, session.core.peerListRefusalText(e.reason))
    } catch (e: kotlinx.coroutines.CancellationException) {
        // Человек нажал другую область, пока шёл этот поход: это не сбой,
        // и говорить о нём нечего. Ответ показывать уже некуда.
        throw e
    } catch (e: Exception) {
        android.util.Log.w("RatatoskVM", label, e)
        val text = session.errorText(e, R.string.error_ygg_settings_failed)
        withContext(Dispatchers.Main) { session._error.value = text }
        PeerListStep.Idle
    }

    override fun setNostrRelays(relays: List<String>) {
        if (session.isCompanion) return
        session.scope.launch(session.settingsLane) {
            try {
                val cleanedRelays = relays.map { it.trim() }.filter { it.isNotEmpty() }
                val client = session.core.client()
                client.setNostrRelays(cleanedRelays)
                client.networkChanged()
                refreshTransportStatus()
            } catch (e: Exception) {
                android.util.Log.w("RatatoskVM", "Failed to set Nostr relays", e)
                withContext(Dispatchers.Main) {
                    session._error.value = e.message?.takeIf { it.isNotBlank() }
                        ?: session.string(R.string.error_nostr_settings_failed)
                }
            }
        }
    }

    override fun setNostrDirect(direct: Boolean) {
        if (session.isCompanion) return
        session.scope.launch(session.settingsLane) {
            try {
                val client = session.core.client()
                client.setNostrDirect(direct)
                client.networkChanged()
                refreshTransportStatus()
            } catch (e: Exception) {
                android.util.Log.w("RatatoskVM", "Failed to set Nostr direct mode", e)
                withContext(Dispatchers.Main) {
                    session._error.value = e.message?.takeIf { it.isNotBlank() }
                        ?: session.string(R.string.error_nostr_settings_failed)
                }
            }
        }
    }

    override fun getNostrWarning(): String = try { org.ratatosk.core.nostrWarning() } catch (e: Exception) { "" }

    override fun getNostrDirectWarning(): String = try { org.ratatosk.core.nostrDirectWarning() } catch (e: Exception) { "" }

    override fun getNostrNoFilesNotice(): String = try { org.ratatosk.core.nostrNoFilesNotice() } catch (e: Exception) { "" }

    override fun getYggMulticastNotice(): String =
        try { org.ratatosk.core.yggMulticastNotice() } catch (e: Exception) { "" }

    override fun getYggMulticastNeedsLanOff(): String =
        try { org.ratatosk.core.yggMulticastNeedsLanOff() } catch (e: Exception) { "" }

    override fun getYggMulticastUnsupported(): String =
        try { org.ratatosk.core.yggMulticastUnsupported() } catch (e: Exception) { "" }

    /** Состояние ступеней приходит событиями ядра. */
    fun onTorStatus(status: FfiTorStatus) {
        _torStatus.value = status
    }

    /** Есть ли у ядра чем поднять эфир; спрашивается при выдаче радио. */
    fun onBtRadio(hasRadio: Boolean) {
        _btHasRadio.value = hasRadio
    }

    fun onMailStatus(status: FfiMailStatus) {
        _mailStatus.value = status
    }

    /** Сессия закрыта: ступени прошлого аккаунта — не наши. */
    fun reset() {
        _transportsEnabled.value = emptyMap()
        _transportsReady.value = emptyMap()
        _torStatus.value = null
        _mailStatus.value = null
        _mailAccount.value = null
        _yggMode.value = FfiYggMode.OFF
        _yggKey.value = null
        _yggAddress.value = null
        _yggPeers.value = emptyList()
        _yggPeersAlive.value = null
        _yggMulticast.value = false
        _yggMulticastSupported.value = false
        _yggPeerRegions.value = emptyList()
        _yggPeerCountries.value = PeerListStep.Idle
        _yggPeerList.value = PeerListStep.Idle
        _mailServers.value = MailServerStep.Idle
        _nostrRelays.value = emptyList()
        _nostrRelaysAlive.value = null
        _nostrNpub.value = null
        _nostrDirect.value = false
        _nostrAdvertisedRelays.value = emptyList()
    }
}
