package dev.hrishikesh.scheduler.engine;

import static dev.hrishikesh.scheduler.engine.SchedulingEngine.EventType.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Event;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Job;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Metrics;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Slice;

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
