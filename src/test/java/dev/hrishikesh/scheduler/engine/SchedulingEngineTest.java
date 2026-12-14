package dev.hrishikesh.scheduler.engine;

import static dev.hrishikesh.scheduler.engine.SchedulingEngine.EventType.*;
import static dev.hrishikesh.scheduler.engine.SchedulingEngine.Algorithm.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Event;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Job;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Metrics;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Slice;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.SliceType;

class SchedulingEngineTest {
    private final SchedulingEngine engine = new SchedulingEngine();

    @Test
    void fcfsRunsToCompletionAndUsesSubmissionOrderForTies() {
        var result = engine.fcfs(List.of(
                new Job("B", 2, 3), new Job("A", 2, 1), new Job("C", 8, 1)));

        assertEquals(List.of(new Slice(null, 0, 2), new Slice("B", 2, 5),
                new Slice("A", 5, 6), new Slice(null, 6, 8), new Slice("C", 8, 9)),
                result.timeline());
        assertEquals(List.of(new Metrics("B", 5, 3, 0, 0), new Metrics("A", 6, 4, 3, 3),
                new Metrics("C", 9, 1, 0, 0)), result.metrics());
        assertEquals(List.of(new Event(0, 2, ARRIVED, "B"), new Event(1, 2, ARRIVED, "A"),
                new Event(2, 2, DISPATCHED, "B"), new Event(3, 5, COMPLETED, "B"),
                new Event(4, 5, DISPATCHED, "A"), new Event(5, 6, COMPLETED, "A"),
                new Event(6, 8, ARRIVED, "C"), new Event(7, 8, DISPATCHED, "C"),
                new Event(8, 9, COMPLETED, "C")), result.trace());
    }

    @Test
    void roundRobinQueuesArrivalsBeforeRequeuingTheRunningJob() {
        var workload = List.of(new Job("A", 0, 4), new Job("B", 1, 1), new Job("C", 2, 2));
        var result = engine.roundRobin(workload, 2);

        assertEquals(List.of(new Slice("A", 0, 2), new Slice("B", 2, 3),
                new Slice("C", 3, 5), new Slice("A", 5, 7)), result.timeline());
        assertEquals(List.of(new Metrics("B", 3, 2, 1, 1), new Metrics("C", 5, 3, 1, 1),
                new Metrics("A", 7, 7, 3, 0)), result.metrics());
        assertEquals(List.of(new Event(0, 0, ARRIVED, "A"), new Event(1, 0, DISPATCHED, "A"),
                new Event(2, 1, ARRIVED, "B"), new Event(3, 2, ARRIVED, "C"),
                new Event(4, 2, QUANTUM_EXPIRED, "A"), new Event(5, 2, DISPATCHED, "B"),
                new Event(6, 3, COMPLETED, "B"), new Event(7, 3, DISPATCHED, "C"),
                new Event(8, 5, COMPLETED, "C"), new Event(9, 5, DISPATCHED, "A"),
                new Event(10, 7, COMPLETED, "A")), result.trace());
        assertEquals(result, engine.roundRobin(workload, 2));
    }

    @Test
    void sjfRunsToCompletionAndUsesInputOrderForEqualBurstsAndArrivals() {
        var result = engine.simulate(List.of(new Job("A", 0, 5), new Job("B", 1, 3),
                new Job("C", 2, 1), new Job("D", 2, 1)), SJF, 1);

        assertEquals(List.of(new Slice("A", 0, 5), new Slice("C", 5, 6),
                new Slice("D", 6, 7), new Slice("B", 7, 10)), result.timeline());
        assertEquals(new Metrics("C", 6, 4, 3, 3), result.metrics().get(1));
    }

    @Test
    void srtfPreemptsOnlyForStrictlyShorterRemainingTime() {
        var workload = List.of(new Job("A", 0, 8), new Job("B", 2, 6),
                new Job("C", 3, 2), new Job("D", 3, 2));
        var result = engine.simulate(workload, SRTF, 1);

        assertEquals(List.of(new Slice("A", 0, 3), new Slice("C", 3, 5), new Slice("D", 5, 7),
                new Slice("A", 7, 12), new Slice("B", 12, 18)), result.timeline());
        assertEquals(List.of(new Event(3, 3, ARRIVED, "C"), new Event(4, 3, ARRIVED, "D"),
                new Event(5, 3, PREEMPTED, "A"), new Event(6, 3, DISPATCHED, "C")),
                result.trace().subList(3, 7));
        assertEquals(new Metrics("A", 12, 12, 4, 0), result.metrics().get(2));
        assertEquals(result, engine.simulate(workload, SRTF, 1));
    }

    @Test
    void priorityRunsToCompletionThenSelectsLowestNumberWithFifoTies() {
        var result = engine.simulate(List.of(new Job("A", 0, 5, 3, 0), new Job("B", 1, 1, 2, 0),
                new Job("C", 2, 2, 0, 1), new Job("D", 2, 1, 0, 0)), PRIORITY, 1);

        assertEquals(List.of(new Slice("A", 0, 5), new Slice("C", 5, 7),
                new Slice("D", 7, 8), new Slice("B", 8, 9)), result.timeline());
        assertEquals(new Metrics("D", 8, 6, 5, 5), result.metrics().get(2));
    }

    @Test
    void multilevelQueueResumesInterruptedQuantumThenRotatesWithinTheQueue() {
        var workload = List.of(new Job("A", 0, 7, 0, 1), new Job("B", 1, 2, 2, 0),
                new Job("C", 2, 2, 0, 1), new Job("D", 3, 1, 4, 0));
        var result = engine.simulate(workload, MULTILEVEL_QUEUE, 3);

        assertEquals(List.of(new Slice("A", 0, 1), new Slice("B", 1, 3), new Slice("D", 3, 4),
                new Slice("A", 4, 6), new Slice("C", 6, 8), new Slice("A", 8, 11), new Slice("A", 11, 12)),
                result.timeline());
        assertEquals(List.of(new Event(3, 1, PREEMPTED, "A"), new Event(4, 1, DISPATCHED, "B")),
                result.trace().subList(3, 5));
        assertEquals(new Metrics("A", 12, 12, 5, 0), result.metrics().getLast());
        assertEquals(result, engine.simulate(workload, MULTILEVEL_QUEUE, 3));
    }

    @Test
    void roundRobinSkipsSwitchCostForSameProcessAndIdleGaps() {
        var result = engine.simulate(List.of(new Job("A", 0, 3), new Job("B", 5, 1)), ROUND_ROBIN, 1, 9);

        assertEquals(List.of(new Slice("A", 0, 1), new Slice("A", 1, 2), new Slice("A", 2, 3),
                new Slice(null, 3, 5), new Slice("B", 5, 6)), result.timeline());
        assertEquals(0, result.contextSwitches());
        assertEquals(0, result.contextSwitchTime());
    }

    @Test
    void srtfChoosesTheNextProcessAfterArrivalsDuringASwitch() {
        var result = engine.simulate(List.of(new Job("A", 0, 8), new Job("B", 1, 4),
                new Job("C", 2, 1)), SRTF, 1, 2);

        assertEquals(List.of(new Slice("A", 0, 1), new Slice(null, 1, 3, SliceType.CONTEXT_SWITCH),
                new Slice("C", 3, 4), new Slice(null, 4, 6, SliceType.CONTEXT_SWITCH),
                new Slice("B", 6, 10), new Slice(null, 10, 12, SliceType.CONTEXT_SWITCH),
                new Slice("A", 12, 19)), result.timeline());
        assertEquals(List.of(new Event(4, 1, CONTEXT_SWITCH_STARTED, null),
                new Event(5, 2, ARRIVED, "C"), new Event(6, 3, DISPATCHED, "C")),
                result.trace().subList(4, 7));
        assertEquals(new Metrics("C", 4, 2, 1, 1), result.metrics().getFirst());
        assertEquals(3, result.contextSwitches());
        assertEquals(6, result.contextSwitchTime());
    }

    @Test
    void emptyWorkloadProducesAnEmptyResult() {
        var result = engine.fcfs(List.of());
        assertTrue(result.timeline().isEmpty());
        assertTrue(result.trace().isEmpty());
        assertTrue(result.metrics().isEmpty());
    }

    @Test
    void rejectsInvalidJobsDuplicateIdsAndNonpositiveQuantum() {
        assertThrows(IllegalArgumentException.class, () -> new Job(" ", 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new Job("A", -1, 1));
        assertThrows(IllegalArgumentException.class, () -> new Job("A", 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> engine.fcfs(List.of(new Job("A", 0, 1), new Job("A", 2, 1))));
        assertThrows(IllegalArgumentException.class,
                () -> engine.roundRobin(List.of(new Job("A", 0, 1)), 0));
    }
}
