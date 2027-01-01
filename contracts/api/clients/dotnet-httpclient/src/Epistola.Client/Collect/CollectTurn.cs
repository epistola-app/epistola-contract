// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

namespace Epistola.Client.Collect;

/// <summary>
/// Whose turn it is when a collector is stopped while the server may be holding its request: who tells
/// the server, once, that the node leaves, and whether an answer still under way may be handled.
/// </summary>
/// <remarks>
/// Stopped while waiting: <see cref="Stop"/> says to tell the server now, which ends the wait, and
/// <see cref="Answered"/> says to drop the answer, as another node is given those results too. Stopped
/// while handling: the batch is finished first, and <see cref="LoopEnded"/> says to tell the server, so
/// the message acknowledges that batch too. Equal to the JVM clients' <c>CollectTurn</c>.
/// </remarks>
internal sealed class CollectTurn
{
    private readonly object _lock = new();
    private bool _looping;
    private bool _stopping;
    private bool _asking;
    private bool _asked;
    private bool _left;

    /// <summary>The poll loop begins.</summary>
    public void LoopStarted()
    {
        lock (_lock)
        {
            _looping = true;
            _stopping = false;
        }
    }

    /// <summary>About to poll. False when the loop was stopped in the meantime: do not poll.</summary>
    public bool Ask()
    {
        lock (_lock)
        {
            if (_looping && _stopping) return false;
            _asking = true;
            _asked = true;
            _left = false;
            return true;
        }
    }

    /// <summary>The answer is there. False when the node has left since: do not handle its results.</summary>
    public bool Answered()
    {
        lock (_lock)
        {
            _asking = false;
            return !_left;
        }
    }

    /// <summary>The poll failed.</summary>
    public void Failed()
    {
        lock (_lock) _asking = false;
    }

    /// <summary>The collector is stopped. True when the caller must tell the server.</summary>
    public bool Stop()
    {
        lock (_lock)
        {
            _stopping = true;
            return (_asking || !_looping) && Leave();
        }
    }

    /// <summary>The poll loop has ended. True when the caller must tell the server.</summary>
    public bool LoopEnded()
    {
        lock (_lock)
        {
            _looping = false;
            return Leave();
        }
    }

    private bool Leave()
    {
        if (_left || !_asked) return false;
        _left = true;
        return true;
    }
}
