package chat.ratatosk.android.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Очередь событий ядра: не теряет их молча и не держит поток ядра.
 *
 * # Отчего она понадобилась
 *
 * События приходили прямо в `MutableSharedFlow` через `tryEmit`, и поток
 * был заведён с `DROP_OLDEST`. Это значит, что `tryEmit` **никогда**
 * не отказывает: при переполнении он выбрасывает самое старое событие
 * и отвечает «принято». Рядом стояла проверка `if (!success)` с записью
 * в журнал — ветка мёртвая, то есть потерю нельзя было даже заметить.
 *
 * А терять там есть что: `MessageReceived` — это сообщение, которое
 * не появится в переписке до следующего перечитывания, и человек о нём
 * не узнает. Шквал же бывает настоящий: приём файла по эфиру шлёт
 * `FileProgress` на каждый чанк.
 *
 * # Как устроено
 *
 * Между ядром и подписчиками стоит очередь без предела. Ядро кладёт
 * событие и уходит — [offer] не ждёт никого. Отдельная корутина достаёт
 * события по одному и отдаёт подписчикам `emit`, который **ждёт** самого
 * медленного из них. Порядок сохраняется: очередь одна и читает её один.
 *
 * Цена названа: вместо потери получается задержка, а вместо ограниченной
 * памяти — очередь, растущая на время этой задержки. Поэтому отставание
 * считается и попадает в журнал ([BACKLOG_STEP]): «молча» здесь не может
 * произойти ни в одну сторону.
 *
 * Поток ядра блокировать нельзя — он везёт его собственную работу, —
 * и именно поэтому очередь без предела: предел означал бы либо ожидание
 * на этом потоке, либо ту же потерю.
 *
 * @param replay сколько последних событий получит подписчик, пришедший позже.
 * @param label имя очереди в журнале.
 */
class EventPump<T : Any>(
    replay: Int,
    extraBufferCapacity: Int,
    private val label: String,
    scope: CoroutineScope,
) {
    private val inbox = Channel<T>(Channel.UNLIMITED)

    // Без `onBufferOverflow`: умолчание — ждать, и ждёт здесь не ядро,
    // а корутина очереди. В этом вся правка.
    private val shared = MutableSharedFlow<T>(
        replay = replay,
        extraBufferCapacity = extraBufferCapacity,
    )

    /** События для подписчиков. */
    val flow = shared.asSharedFlow()

    /** Сколько подписчиков слушает. Нужно проверкам и объясняет журнал. */
    val subscribers: StateFlow<Int> = shared.subscriptionCount

    private val queued = AtomicLong()
    private val delivered = AtomicLong()

    /** Об отставании какого размера уже сказано — чтобы не писать на каждое. */
    private val said = AtomicLong()

    init {
        scope.launch {
            for (event in inbox) {
                shared.emit(event)
                delivered.incrementAndGet()
                if (backlog() < BACKLOG_STEP) said.set(0)
            }
        }
    }

    /** Положить событие в очередь. Не ждёт и не отказывает. */
    fun offer(event: T) {
        queued.incrementAndGet()
        val sent = inbox.trySend(event)
        if (sent.isFailure) {
            // Очередь без предела отказывает только закрытой, а закрыть её
            // нам нечем. Значит это не переполнение, а умершая корутина —
            // и тогда события не придут вовсе, о чём надо сказать громко.
            android.util.Log.e(TAG, "очередь «$label» не приняла событие: ${sent.exceptionOrNull()}")
            return
        }
        val behind = backlog()
        if (behind >= BACKLOG_STEP && behind >= said.get() + BACKLOG_STEP) {
            said.set(behind)
            android.util.Log.w(TAG, "очередь «$label» отстаёт на $behind: подписчик не успевает")
        }
    }

    /**
     * Забыть всё, что не роздано, и повтор заодно.
     *
     * Зовётся при выходе из аккаунта: события прошлого аккаунта новому
     * чужие. Корутина может в этот миг отдавать одно событие — оно
     * дойдёт, и это не беда: одно чужое событие о чате, которого больше
     * нет, подписчики разбирают молча, а ждать её остановки значило бы
     * держать выход из аккаунта.
     */
    fun forget() {
        while (inbox.tryReceive().isSuccess) {
            delivered.incrementAndGet()
        }
        said.set(0)
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        shared.resetReplayCache()
    }

    private fun backlog(): Long = queued.get() - delivered.get()

    private companion object {
        const val TAG = "RatatoskCore"

        /** Через сколько непрожёванных событий жаловаться в журнал. */
        const val BACKLOG_STEP = 100L
    }
}
