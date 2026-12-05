package chat.ratatosk.android.ui.model

import android.app.Application
import androidx.annotation.StringRes
import chat.ratatosk.android.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Общее для всех моделей: область корутин, настройки, приложение и ошибка,
 * которую видит человек.
 *
 * Появился при разрезке `RatatoskViewModel`: он оброс тремя тысячами строк,
 * и каждая новая правка требовала держать в голове весь файл. Модели по
 * назначению делят это состояние, а не копируют.
 */
class SessionContext(
    val app: Application,
    val scope: CoroutineScope,
    val settings: SettingsRepository,
    /** Ядро за швом: в тестах сюда кладут двойника. */
    val core: Backend = CoreBackend,
    /** Секрет устройства для базы аккаунта; в тестах — свой. */
    val secrets: chat.ratatosk.android.data.DeviceSecrets =
        chat.ratatosk.android.data.KeystoreSecrets(app),
    /** Строки ресурсов: в тестах ресурсов нет, а ошибки показывать надо. */
    private val strings: (Int) -> String = { app.getString(it) },
) {
    internal val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** Второй экран телефона, а не полный клиент. */
    val isCompanion: Boolean get() = core.isCompanion

    /**
     * Есть ли связь с телефоном (у компаньона). Нужен нескольким моделям:
     * без связи команды уходят в пустоту, и звать их незачем.
     */
    /** Какой аккаунт открыт; `null` — никакой. Настройки у каждого свои. */
    internal val _activeAccountId = MutableStateFlow(core.activeAccountId)
    val activeAccountId: StateFlow<String?> = _activeAccountId.asStateFlow()

    internal val _isCompanionLinked = MutableStateFlow(false)
    val isCompanionLinked: StateFlow<Boolean> = _isCompanionLinked.asStateFlow()

    fun string(@StringRes id: Int): String = strings(id)

    /**
     * Слова к ошибке ядра.
     *
     * У отказов, которые ядро отдаёт перечислением, свой текст — и только
     * он: `message` у них выглядит как `reason=NO_RIGHT`, и показать такое
     * человеку нельзя. Таких отказов четыре: канал (§15) и три похода —
     * за публичным списком пиров меша (0.2.7), за реле поближе (0.3)
     * и за перечнем chatmail-серверов (0.5).
     */
    fun errorText(e: Throwable, @StringRes fallback: Int? = null): String? = when {
        e is org.ratatosk.core.RatatoskException.Channel -> core.refusalText(e.reason)
        e is org.ratatosk.core.RatatoskException.PeerList -> core.peerListRefusalText(e.reason)
        e is org.ratatosk.core.RatatoskException.RelayList -> core.relayListRefusalText(e.reason)
        e is org.ratatosk.core.RatatoskException.MailServerList ->
            core.mailServerListRefusalText(e.reason)
        !e.message.isNullOrBlank() -> e.message
        fallback != null -> string(fallback)
        else -> null
    }

    fun clearError() {
        _error.value = null
    }

    /**
     * Дорожка для настроек: команд, перезаписывающих в ядре одно и то же.
     *
     * **Пул порядок не обещает.** `Dispatchers.IO` держит десятки потоков,
     * и две команды, пущенные одна за другой, доходят до ядра в любом
     * порядке. Это не рассуждение: проверка
     * `twoQuickCommandsReachTheCoreInOrder` ловила переворот два раза
     * из двадцати — фото ставили, потом снимали, а в ядре оставалось
     * поставленное. У переключателя ступени то же кончается хуже: ядро
     * с одним состоянием, галочка с другим, и расходятся они надолго.
     *
     * Поэтому настройки идут по одной дорожке и в порядке отправки.
     *
     * **Что сюда не отправляют.** Чтения, передачу файлов, выгрузку,
     * слияние и создание ящика: порядок им безразличен, а очередь
     * задержала бы их друг за другом — долгий вызов ядра идёт секундами,
     * и ожидание было бы видно на экране.
     *
     * **Что обещано:** вызовы ядра уходят в порядке нажатий. **Чего нет:**
     * порядка, в котором экран потом перечитает состояние, — перечитывание
     * возвращается через главный поток и живёт своей жизнью.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val settingsLane = Dispatchers.IO.limitedParallelism(1)

    /**
     * Команда в фоне.
     *
     * [logLabel] — только для журнала; человеку показываются **слова ядра**,
     * а если их нет — запасной текст [fallback]. Склеивать английскую
     * приставку с сообщением ядра нельзя: получается полфразы на чужом языке.
     */
    fun io(
        logLabel: String,
        @StringRes fallback: Int? = null,
        block: suspend () -> Unit,
    ): Job = run(Dispatchers.IO, logLabel, fallback, block)

    /** Как [io], но в общей очереди настроек — см. [settingsLane]. */
    fun setting(
        logLabel: String,
        @StringRes fallback: Int? = null,
        block: suspend () -> Unit,
    ): Job = run(settingsLane, logLabel, fallback, block)

    private fun run(
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        logLabel: String,
        @StringRes fallback: Int?,
        block: suspend () -> Unit,
    ): Job = scope.launch(dispatcher) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("RatatoskVM", logLabel, e)
            if (fallback != null) {
                val text = errorText(e, fallback) ?: string(fallback)
                withContext(Dispatchers.Main) { _error.value = text }
            }
        }
    }
}
