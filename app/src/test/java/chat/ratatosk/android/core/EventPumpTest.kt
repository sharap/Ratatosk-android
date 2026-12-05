package chat.ratatosk.android.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Очередь событий ядра: что она обещает и чем за это платит. */
class EventPumpTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        scope.cancel()
    }

    /** @param what считается на момент отказа: в отчёте нужен счёт, а не намерение. */
    private fun waitUntil(what: () -> String, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (check()) return
            Thread.sleep(2)
        }
        throw AssertionError("не дождались: ${what()}")
    }

    /**
     * Медленный подписчик получает события позже — но все и в порядке.
     *
     * Это и есть находка, из-за которой очередь появилась: прежде события
     * шли в поток через `tryEmit` с `DROP_OLDEST`, то есть при шквале
     * самое старое выбрасывалось, а вызывающему отвечали «принято».
     * Возврат поломки проверен: с `DROP_OLDEST` эта проверка теряет
     * больше половины событий.
     *
     * Запас по буферу намеренно маленький (64 против двух тысяч событий):
     * без очереди потеря обязательна.
     */
    @Test
    fun aSlowSubscriberGetsEveryEventInOrder() {
        val pump = EventPump<Int>(replay = 0, extraBufferCapacity = 64, label = "проба", scope = scope)
        val got = CopyOnWriteArrayList<Int>()
        scope.launch {
            pump.flow.collect {
                got += it
                // Подписчик, не поспевающий за шквалом: ровно тот случай,
                // в котором события и пропадали.
                if (it % 200 == 0) Thread.sleep(2)
            }
        }
        waitUntil({ "подписчик встал" }) { pump.subscribers.value == 1 }

        val sent = 2_000
        repeat(sent) { pump.offer(it) }

        waitUntil({ "всё роздано: пришло ${got.size} из $sent" }) { got.size == sent }
        assertEquals("ни одно событие не потеряно", sent, got.size)
        assertEquals("порядок сохранён", (0 until sent).toList(), got.toList())
    }

    /**
     * Ядро не ждёт подписчика.
     *
     * Поток, на котором ядро зовёт обратный вызов, везёт его собственную
     * работу: заняв его на время перерисовки экрана, мы остановили бы
     * доставку. Поэтому [EventPump.offer] обязан возвращаться сразу —
     * даже когда подписчик встал надолго.
     *
     * Срок взят с большим запасом: две тысячи `offer` — это микросекунды,
     * а подписчик здесь спит полсекунды. Проверка ловит не «медленно»,
     * а «ждём подписчика», то есть замену очереди на предел с ожиданием.
     */
    @Test
    fun offeringDoesNotWaitForTheSubscriber() {
        val pump = EventPump<Int>(replay = 0, extraBufferCapacity = 8, label = "проба", scope = scope)
        val got = CopyOnWriteArrayList<Int>()
        scope.launch {
            pump.flow.collect {
                if (it == 0) Thread.sleep(500)
                got += it
            }
        }
        waitUntil({ "подписчик встал" }) { pump.subscribers.value == 1 }

        pump.offer(0)
        val started = System.currentTimeMillis()
        repeat(2_000) { pump.offer(it + 1) }
        val spent = System.currentTimeMillis() - started

        assertTrue("раздача задержала ядро на $spent мс", spent < 200)
        waitUntil({ "подписчик догнал: пришло ${got.size} из 2001" }) { got.size == 2_001 }
    }
}
