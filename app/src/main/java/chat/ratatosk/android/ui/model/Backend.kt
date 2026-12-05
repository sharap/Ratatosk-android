package chat.ratatosk.android.ui.model

import android.content.Context
import chat.ratatosk.android.core.RatatoskCore
import kotlinx.coroutines.flow.Flow
import org.ratatosk.core.FfiAccount
import org.ratatosk.core.FfiArchivePeek
import org.ratatosk.core.FfiArchiveUnlock
import org.ratatosk.core.FfiCompanionEvent
import org.ratatosk.core.FfiEvent
import org.ratatosk.core.FfiExportScope
import org.ratatosk.core.FfiExported
import org.ratatosk.core.FfiImported
import org.ratatosk.core.RatatoskClientInterface
import org.ratatosk.core.RatatoskCompanionInterface

/**
 * Обязательные тексты §15: каждый показывается **до** действия
 * и своему человеку.
 */
enum class ChannelNotice {
    /**
     * До предпросмотра: владелец узнает, что кто-то интересуется
     * каналом, — даже если человек потом откажется (§15).
     */
    PREVIEW,

    /** Когда ожидание ушло на медленный путь (§10.5). */
    SLOW_PATH,

    /** До заведения открытого канала, до подписки на него и до показа ссылки. */
    OPEN,

    /** Только подписывающемуся, до `subscribe_to_channel`. */
    PRIVATE,

    /** При выдаче права «впускать» (§6.5), а не при снятии. */
    ADMITTER_GRANT,

    /** До поворота ключа: кнопка называется последствием (§6.4). */
    KEY_ROTATION,

    /** До показа ссылки: в неё попадает наш адрес (§10.2). */
    SHARING,

    /** До объявления себя раздающим (§7.5.1). */
    SEEDING,
}

/**
 * Ядро — таким, каким его видят модели.
 *
 * Шов ради проверок: за ним живёт `RatatoskCore` с настоящей библиотекой,
 * а в тестах — подставной двойник, и модели можно гонять без ядра, сети
 * и телефона. Границу провели по тому, что модели действительно зовут:
 * почти всё это `client()` и `companion()` — объекты ядра, у которых
 * uniffi любезно сгенерировал интерфейсы.
 */
interface Backend {
    /** Второй экран телефона, а не полный клиент. */
    val isCompanion: Boolean

    /** Сессия поднята: есть клиент или связь со вторым экраном. */
    val isInitialized: Boolean

    /** Какой аккаунт открыт; `null` — никакой. */
    val activeAccountId: String?

    val events: Flow<FfiEvent>
    val companionEvents: Flow<FfiCompanionEvent>

    /** Бросает, если сессии нет: звать только там, где она заведомо есть. */
    fun client(): RatatoskClientInterface
    fun companion(): RatatoskCompanionInterface

    // Аккаунты: они живут в реестре, а не в клиенте.
    fun listAccounts(): List<FfiAccount>
    fun createAccount(label: String): FfiAccount
    fun openAccount(accountId: ByteArray, pin: String?, deviceKey: ByteArray?, displayName: String)
    fun wipeAccount(accountId: ByteArray)
    /** Ищет скрытый аккаунт по PIN; `null` — такого нет. */
    fun findHidden(pin: String): ByteArray?

    // Архив переписки.
    fun exportHistory(path: String, scope: FfiExportScope, phrase: String?): FfiExported
    fun importArchive(context: Context, path: String, unlock: FfiArchiveUnlock, label: String): FfiImported
    fun peekArchive(path: String): FfiArchivePeek

    fun openCompanion(inviteUri: String, port: UShort, peerAddr: String?, cachePath: String?, torDir: String?)

    // Этим нужен контекст: радио и журнал — вещи системные.
    fun ensureBtRadio(context: Context): Boolean
    fun hasBtRadio(): Boolean
    fun coreLogFile(context: Context): java.io.File

    /**
     * Слова к отказу канала (§15). Свой текст писать нельзя: причин
     * двенадцать, и половина различается оттенком, который человеку
     * важен, — «нет права» против «право есть, выдача бессмысленна».
     */
    fun refusalText(reason: org.ratatosk.core.FfiChannelRefusal): String

    /**
     * Слова к отказу похода за публичным списком пиров меша (0.2.7).
     *
     * Своего текста писать нельзя, как и у отказа канала: причины
     * различаются действием человека, и на двух клиентах они обязаны
     * звучать одинаково. Зеркало из пяти строк здесь когда-то было —
     * ядро текст обещало, а наружу не выводило, — и успело разойтись
     * с ядром на первой же правке причин. Теперь зовётся ядро.
     */
    fun peerListRefusalText(reason: org.ratatosk.core.FfiPeerListRefusal): String

    /** Слова к отказу похода за реле (0.3, дополнение); свой не писать. */
    fun relayListRefusalText(reason: org.ratatosk.core.FfiRelayListRefusal): String

    /** Слова к отказу похода за перечнем chatmail-серверов (0.5); свой не писать. */
    fun mailServerListRefusalText(reason: org.ratatosk.core.FfiMailServerListRefusal): String

    /**
     * Чем платят за поход за перечнем chatmail-серверов (0.5).
     *
     * Показать **до** нажатия: кого спрашивать, выбрали мы, и источник
     * увидит, что с этого адреса ищут сервер. Тем же текстом ядро говорит,
     * что серверов не проверяло, — и поэтому он нужен не только перед
     * походом, но и рядом с принесённым.
     */
    fun mailServerSourceNotice(): String

    /** Текст §15 — слова ядра; свой писать нельзя. */
    fun channelNotice(which: ChannelNotice): String

    /**
     * Слова к признаку канала (§15).
     *
     * На границе, а не в клиенте: признак обязан говорить то, что
     * протокол на самом деле знает, а строка в Kotlin разошлась бы
     * с поведением на первой же правке.
     */
    fun channelSignalText(signal: org.ratatosk.core.FfiChannelSignal): String

    /**
     * Слова к метке «до владельца канала не доехало» (§15).
     *
     * `false` у `FfiMessage::in_the_channel` значит ровно это — не
     * «удалили» и не «подделка», — и объяснять разницу должен текст
     * ядра, а не наша догадка.
     */
    fun messageNotInTheChannelText(): String

    /** Что показывать, пока канал не открылся (§10.5) — словами ядра. */
    fun channelWaitingText(waiting: org.ratatosk.core.FfiWaiting): String

    /** Предлагать ли кнопку «сообщить, когда откроется» (§10.5). */
    fun channelWaitingOffersNotification(waiting: org.ratatosk.core.FfiWaiting): Boolean

    /**
     * Чем платит сужение круга отдачи (§12).
     *
     * Отдельно от [channelNotice]: этот текст не про канал, а про то,
     * кому мы отдаём блоки — и сказать его надо **до** затягивания.
     */
    fun sharingLevelNotice(): String
}

/** Настоящее ядро. */
object CoreBackend : Backend {
    override val isCompanion: Boolean get() = RatatoskCore.isCompanionMode()
    override val isInitialized: Boolean get() = RatatoskCore.isInitialized()
    override val activeAccountId: String? get() = RatatoskCore.getActiveAccountId()

    override val events: Flow<FfiEvent> get() = RatatoskCore.events
    override val companionEvents: Flow<FfiCompanionEvent> get() = RatatoskCore.companionEvents

    override fun client(): RatatoskClientInterface = RatatoskCore.getClient()
    override fun companion(): RatatoskCompanionInterface = RatatoskCore.getCompanion()

    override fun listAccounts(): List<FfiAccount> = RatatoskCore.listAccounts()
    override fun createAccount(label: String): FfiAccount = RatatoskCore.createAccount(label)

    override fun openAccount(accountId: ByteArray, pin: String?, deviceKey: ByteArray?, displayName: String) {
        RatatoskCore.initialize(accountId, pin, deviceKey, displayName)
    }

    override fun wipeAccount(accountId: ByteArray) = RatatoskCore.wipeAccount(accountId)
    override fun findHidden(pin: String): ByteArray? = RatatoskCore.findHidden(pin)

    override fun exportHistory(path: String, scope: FfiExportScope, phrase: String?): FfiExported =
        RatatoskCore.exportHistory(path, scope, phrase)

    override fun importArchive(context: Context, path: String, unlock: FfiArchiveUnlock, label: String): FfiImported =
        RatatoskCore.importArchive(context, path, unlock, label)

    override fun peekArchive(path: String): FfiArchivePeek = RatatoskCore.peekArchive(path)

    override fun openCompanion(inviteUri: String, port: UShort, peerAddr: String?, cachePath: String?, torDir: String?) {
        RatatoskCore.initializeCompanion(inviteUri, port, peerAddr, cachePath, torDir)
    }

    override fun ensureBtRadio(context: Context): Boolean = RatatoskCore.ensureBtRadio(context)
    override fun hasBtRadio(): Boolean = RatatoskCore.hasBtRadio()
    override fun coreLogFile(context: Context): java.io.File = RatatoskCore.coreLogFile(context)

    override fun refusalText(reason: org.ratatosk.core.FfiChannelRefusal): String =
        org.ratatosk.core.channelRefusalText(reason)

    override fun peerListRefusalText(reason: org.ratatosk.core.FfiPeerListRefusal): String =
        org.ratatosk.core.peerListRefusalText(reason)

    override fun relayListRefusalText(reason: org.ratatosk.core.FfiRelayListRefusal): String =
        org.ratatosk.core.relayListRefusalText(reason)

    override fun mailServerListRefusalText(
        reason: org.ratatosk.core.FfiMailServerListRefusal,
    ): String = org.ratatosk.core.mailServerListRefusalText(reason)

    override fun mailServerSourceNotice(): String = org.ratatosk.core.mailServerSourceNotice()

    override fun channelNotice(which: ChannelNotice): String = when (which) {
        ChannelNotice.OPEN -> org.ratatosk.core.openChannelNotice()
        ChannelNotice.PRIVATE -> org.ratatosk.core.privateChannelNotice()
        ChannelNotice.ADMITTER_GRANT -> org.ratatosk.core.admitterGrantNotice()
        ChannelNotice.KEY_ROTATION -> org.ratatosk.core.keyRotationNotice()
        ChannelNotice.SHARING -> org.ratatosk.core.sharingNotice()
        ChannelNotice.SEEDING -> org.ratatosk.core.seedingNotice()
        ChannelNotice.PREVIEW -> org.ratatosk.core.channelPreviewNotice()
        ChannelNotice.SLOW_PATH -> org.ratatosk.core.channelSlowPathNotice()
    }

    override fun sharingLevelNotice(): String = org.ratatosk.core.sharingLevelNotice()

    override fun channelSignalText(signal: org.ratatosk.core.FfiChannelSignal): String =
        org.ratatosk.core.channelSignalText(signal)

    override fun messageNotInTheChannelText(): String =
        org.ratatosk.core.messageNotInTheChannelText()

    override fun channelWaitingText(waiting: org.ratatosk.core.FfiWaiting): String =
        org.ratatosk.core.channelWaitingText(waiting)

    override fun channelWaitingOffersNotification(waiting: org.ratatosk.core.FfiWaiting): Boolean =
        org.ratatosk.core.channelWaitingOffersANotification(waiting)
}
