# SPDX-FileCopyrightText: Epistola Nederland B.V.
#
# SPDX-License-Identifier: EUPL-1.2

"""Who tells the server that a node leaves, and what happens with an answer still under way."""

import pytest

from epistola_client import ResultCollector
from epistola_client.collect.result_collector import _CollectTurn, _was_held


def test_stopped_while_waiting_the_one_who_stops_tells_the_server_and_the_answer_is_dropped():
    turn = _CollectTurn()
    turn.loop_started()
    assert turn.ask()
    assert turn.stop()
    assert not turn.answered()
    assert not turn.loop_ended()


def test_stopped_while_handling_the_loop_tells_the_server_when_the_batch_is_done():
    turn = _CollectTurn()
    turn.loop_started()
    turn.ask()
    assert turn.answered()
    assert not turn.stop()
    assert not turn.stop()
    assert turn.loop_ended()


def test_a_loop_that_was_stopped_does_not_ask_again():
    turn = _CollectTurn()
    turn.loop_started()
    turn.stop()
    assert not turn.ask()
    assert not turn.loop_ended()


def test_without_a_loop_stop_tells_the_server_and_a_later_poll_brings_the_node_back():
    turn = _CollectTurn()
    turn.ask()
    turn.answered()
    assert turn.stop()
    assert not turn.stop()
    assert turn.ask()
    assert turn.answered()


@pytest.mark.parametrize(
    "answered_after, wait_seconds, held",
    [(20, 20, True), (10, 20, True), (9.9, 20, False), (0.003, 1, False), (60, 0, False)],
)
def test_an_empty_answer_counts_as_a_wait_from_half_the_time_asked_for(answered_after, wait_seconds, held):
    assert _was_held(answered_after, wait_seconds) is held


@pytest.mark.parametrize("seconds", [-1, 26, 1.5])
def test_refuses_a_wait_the_contract_does_not_allow(seconds):
    with pytest.raises(ValueError):
        ResultCollector.builder().wait_seconds(seconds)
