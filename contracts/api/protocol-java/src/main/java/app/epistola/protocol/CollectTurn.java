// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.protocol;

/**
 * Whose turn it is when a collector is stopped while the server may be holding its request.
 *
 * <p>A collector that waits for results can be stopped at three moments: while it waits for an answer,
 * while it handles a batch, and in between. The server has to be told once that the node leaves, with
 * the acknowledgement of everything that was handled, and a batch that arrives after that must not be
 * handled: another node is given it too. This decides, under one lock, who tells the server and what
 * happens with an answer that is still under way.
 *
 * <ul>
 *   <li>Stopped while waiting: {@link #stop()} says to tell the server now, which ends the wait, and
 *       {@link #answered()} says to drop the answer.
 *   <li>Stopped while handling: the batch is finished first, and {@link #loopEnded()} says to tell the
 *       server, so the message acknowledges that batch too.
 * </ul>
 *
 * <p>Thread-safe. It holds the decision only: no I/O.
 */
public final class CollectTurn {

    private boolean looping;
    private boolean stopping;
    private boolean asking;
    private boolean asked;
    private boolean left;

    /** The poll loop begins. */
    public synchronized void loopStarted() {
        looping = true;
        stopping = false;
    }

    /** About to poll. False when the loop was stopped in the meantime: do not poll. */
    public synchronized boolean ask() {
        if (looping && stopping) {
            return false;
        }
        asking = true;
        asked = true;
        left = false;
        return true;
    }

    /** The answer is there. False when the node has left since: do not handle its results. */
    public synchronized boolean answered() {
        asking = false;
        return !left;
    }

    /** The poll failed. */
    public synchronized void failed() {
        asking = false;
    }

    /** The collector is stopped. True when the caller must tell the server that the node leaves. */
    public synchronized boolean stop() {
        stopping = true;
        return (asking || !looping) && leave();
    }

    /** The poll loop has ended. True when the caller must tell the server that the node leaves. */
    public synchronized boolean loopEnded() {
        looping = false;
        return leave();
    }

    private boolean leave() {
        if (left || !asked) {
            return false;
        }
        left = true;
        return true;
    }
}
