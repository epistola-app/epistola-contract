// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CollectTurnTest {

    private final CollectTurn turn = new CollectTurn();

    @Test
    void stopped_while_waiting_the_one_who_stops_tells_the_server_and_the_answer_is_dropped() {
        turn.loopStarted();
        assertTrue(turn.ask());
        assertTrue(turn.stop());
        assertFalse(turn.answered());
        assertFalse(turn.loopEnded(), "told once");
    }

    @Test
    void stopped_while_handling_the_loop_tells_the_server_when_the_batch_is_done() {
        turn.loopStarted();
        turn.ask();
        assertTrue(turn.answered());
        assertFalse(turn.stop());
        assertFalse(turn.stop(), "also when stopped twice");
        assertTrue(turn.loopEnded());
    }

    @Test
    void stopped_after_a_poll_that_failed_the_loop_tells_the_server() {
        turn.loopStarted();
        turn.ask();
        turn.failed();
        assertFalse(turn.stop());
        assertTrue(turn.loopEnded());
    }

    @Test
    void a_loop_that_was_stopped_does_not_ask_again() {
        turn.loopStarted();
        turn.stop();
        assertFalse(turn.ask());
        assertFalse(turn.loopEnded(), "it never asked, so the server does not know the node");
    }

    @Test
    void without_a_loop_stop_tells_the_server_and_a_later_poll_brings_the_node_back() {
        turn.ask();
        turn.answered();
        assertTrue(turn.stop());
        assertFalse(turn.stop(), "told once");
        assertTrue(turn.ask());
        assertTrue(turn.answered());
        assertTrue(turn.stop());
    }

    @Test
    void a_collector_can_be_started_again() {
        turn.loopStarted();
        turn.ask();
        turn.stop();
        turn.answered();
        turn.loopEnded();
        turn.loopStarted();
        assertTrue(turn.ask());
        assertTrue(turn.answered());
    }

    /** Whatever the moment: told exactly once, and never told before a batch that is still handled. */
    @Test
    void whenever_it_is_stopped_the_server_is_told_once_and_after_the_last_batch() throws Exception {
        for (int i = 0; i < 2_000; i++) {
            CollectTurn race = new CollectTurn();
            AtomicInteger told = new AtomicInteger();
            AtomicInteger handledAfterLeaving = new AtomicInteger();
            race.loopStarted();
            race.ask();
            CyclicBarrier start = new CyclicBarrier(2);
            Thread stopper = new Thread(() -> {
                await(start);
                if (race.stop()) {
                    told.incrementAndGet();
                }
            });
            stopper.start();
            await(start);
            if (race.answered() && told.get() > 0) {
                handledAfterLeaving.incrementAndGet();
            }
            if (race.loopEnded()) {
                told.incrementAndGet();
            }
            stopper.join();
            assertEquals(1, told.get());
            assertEquals(0, handledAfterLeaving.get());
        }
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
