package dev.hrishikesh.scheduler.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class SchedulingEngine {
    public Result fcfs(List<Job> workload) {
        return simulate(workload, Integer.MAX_VALUE);
    }

    public Result roundRobin(List<Job> workload, int quantum) {
        if (quantum <= 0) {
            throw new IllegalArgumentException("Round Robin quantum must be positive");
        }
        return simulate(workload, quantum);
    }

    private Result simulate(List<Job> workload, int sliceLimit) {
        List<Job> jobs = List.copyOf(workload);
        Set<String> ids = new HashSet<>();
        for (Job job : jobs) {
            if (!ids.add(job.id())) {
                throw new IllegalArgumentException("Duplicate process ID: " + job.id());
            }
        }

        List<PendingJob> arrivals = jobs.stream()
                .sorted(Comparator.comparingInt(Job::arrival))
                .map(PendingJob::new)
                .toList();
        var ready = new ArrayDeque<PendingJob>();
        var timeline = new ArrayList<Slice>();
        var trace = new ArrayList<Event>();
        var metrics = new ArrayList<Metrics>();
        int nextArrival = 0;
        long clock = 0;

        while (nextArrival < arrivals.size() || !ready.isEmpty()) {
            if (ready.isEmpty() && arrivals.get(nextArrival).job.arrival() > clock) {
                long resumeAt = arrivals.get(nextArrival).job.arrival();
                timeline.add(new Slice(null, clock, resumeAt));
                clock = resumeAt;
            }
            while (nextArrival < arrivals.size() && arrivals.get(nextArrival).job.arrival() <= clock) {
                PendingJob arriving = arrivals.get(nextArrival++);
                ready.addLast(arriving);
                record(trace, arriving.job.arrival(), EventType.ARRIVED, arriving.job.id());
            }

            PendingJob running = ready.removeFirst();
            String id = running.job.id();
            if (running.firstDispatch == -1) {
                running.firstDispatch = clock;
            }
            record(trace, clock, EventType.DISPATCHED, id);
            int duration = Math.min(running.remaining, sliceLimit);
            long end = clock + duration;
            timeline.add(new Slice(id, clock, end));
            running.remaining -= duration;

            // Arrivals at the slice boundary join the queue before a preempted job.
            while (nextArrival < arrivals.size() && arrivals.get(nextArrival).job.arrival() <= end) {
                PendingJob arriving = arrivals.get(nextArrival++);
                ready.addLast(arriving);
                record(trace, arriving.job.arrival(), EventType.ARRIVED, arriving.job.id());
            }
            clock = end;
            if (running.remaining == 0) {
                record(trace, clock, EventType.COMPLETED, id);
                long turnaround = clock - running.job.arrival();
                metrics.add(new Metrics(id, clock, turnaround, turnaround - running.job.burst(),
                        running.firstDispatch - running.job.arrival()));
            } else {
                record(trace, clock, EventType.QUANTUM_EXPIRED, id);
                ready.addLast(running);
            }
        }
        return new Result(timeline, trace, metrics);
    }

    private static void record(List<Event> trace, long time, EventType type, String id) {
        trace.add(new Event(trace.size(), time, type, id));
    }

    public record Job(String id, int arrival, int burst) {
        public Job {
            if (id == null || id.isBlank() || arrival < 0 || burst <= 0) {
                throw new IllegalArgumentException("A process needs an ID, nonnegative arrival, and positive burst");
            }
        }
    }

    public record Slice(String processId, long start, long end) {}

    public enum EventType {
        ARRIVED, DISPATCHED, QUANTUM_EXPIRED, COMPLETED
    }

    public record Event(int sequence, long time, EventType type, String processId) {}

    public record Metrics(String processId, long completion, long turnaround, long waiting, long response) {}

    public record Result(List<Slice> timeline, List<Event> trace, List<Metrics> metrics) {
        public Result {
            timeline = List.copyOf(timeline);
            trace = List.copyOf(trace);
            metrics = List.copyOf(metrics);
        }
    }

    private static final class PendingJob {
        private final Job job;
        private int remaining;
        private long firstDispatch = -1;

        private PendingJob(Job job) {
            this.job = job;
            remaining = job.burst();
        }
    }
}
