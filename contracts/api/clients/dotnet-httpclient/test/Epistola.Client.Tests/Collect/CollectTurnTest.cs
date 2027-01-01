// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

using System;
using Epistola.Client.Collect;
using Xunit;

namespace Epistola.Client.Tests.Collect;

public class CollectTurnTest
{
    private readonly CollectTurn _turn = new();

    [Fact]
    public void StoppedWhileWaitingTheOneWhoStopsTellsTheServerAndTheAnswerIsDropped()
    {
        _turn.LoopStarted();
        Assert.True(_turn.Ask());
        Assert.True(_turn.Stop());
        Assert.False(_turn.Answered());
        Assert.False(_turn.LoopEnded());
    }

    [Fact]
    public void StoppedWhileHandlingTheLoopTellsTheServerWhenTheBatchIsDone()
    {
        _turn.LoopStarted();
        _turn.Ask();
        Assert.True(_turn.Answered());
        Assert.False(_turn.Stop());
        Assert.False(_turn.Stop());
        Assert.True(_turn.LoopEnded());
    }

    [Fact]
    public void ALoopThatWasStoppedDoesNotAskAgain()
    {
        _turn.LoopStarted();
        _turn.Stop();
        Assert.False(_turn.Ask());
        Assert.False(_turn.LoopEnded());
    }

    [Fact]
    public void WithoutALoopStopTellsTheServerAndALaterPollBringsTheNodeBack()
    {
        _turn.Ask();
        _turn.Answered();
        Assert.True(_turn.Stop());
        Assert.False(_turn.Stop());
        Assert.True(_turn.Ask());
        Assert.True(_turn.Answered());
    }

    [Theory]
    [InlineData(20_000, 20, true)]
    [InlineData(10_000, 20, true)]
    [InlineData(9_999, 20, false)]
    [InlineData(3, 1, false)]
    [InlineData(60_000, 0, false)]
    public void AnEmptyAnswerCountsAsAWaitFromHalfTheTimeAskedFor(long answeredAfterMs, int waitSeconds, bool held) =>
        Assert.Equal(held, ResultCollector.WasHeld(answeredAfterMs, waitSeconds));

    [Theory]
    [InlineData(-1)]
    [InlineData(26)]
    public void RefusesAWaitTheContractDoesNotAllow(int seconds) =>
        Assert.Throws<ArgumentException>(() => ResultCollector.Builder().WaitSeconds(seconds));
}
