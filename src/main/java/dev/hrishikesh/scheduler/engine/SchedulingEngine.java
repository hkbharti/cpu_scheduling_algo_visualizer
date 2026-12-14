package dev.hrishikesh.scheduler.engine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

public final class SchedulingEngine {
    public enum Algorithm {
        FCFS, ROUND_ROBIN, SJF, SRTF, PRIORITY, MULTILEVEL_QUEUE;

        public boolean usesQuantum() {
            return this == ROUND_ROBIN || this == MULTILEVEL_QUEUE;
        }

        public boolean preemptsOnArrival() {
            return this == SRTF || this == MULTILEVEL_QUEUE;
        }
    }

    public Result fcfs(List<Job> workload) {
        return simulate(workload, Algorithm.FCFS, Integer.MAX_VALUE);
    }

    public Result roundRobin(List<Job> workload, int quantum) {
        return simulate(workload, Algorithm.ROUND_ROBIN, quantum);
    }

    public Result simulate(List<Job> workload, Algorithm algorithm, int quantum) {
        return simulate(workload, algorithm, quantum, 0);
    }

    public Result simulate(List<Job> workload, Algorithm algorithm, int quantum, int contextSwitchCost) {
        if (quantum <= 0) {
            throw new IllegalArgumentException("Quantum must be positive");
        }
        if (contextSwitchCost < 0) {
            throw new IllegalArgumentException("Context-switch cost must be nonnegative");
        }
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
        Comparator<PendingJob> rank = switch (algorithm) {
            case SJF, SRTF -> Comparator.comparingInt(pending -> pending.remaining);
            case PRIORITY -> Comparator.comparingInt(pending -> pending.job.priority());
            case MULTILEVEL_QUEUE -> Comparator.comparingInt(pending -> pending.job.queue());
            case FCFS, ROUND_ROBIN -> (first, second) -> 0;
        };
        var ready = new PriorityQueue<>(rank.thenComparingLong(pending -> pending.readyOrder));
        var timeline = new ArrayList<Slice>();
        var trace = new ArrayList<Event>();
        var metrics = new ArrayList<Metrics>();
        int nextArrival = 0;
        long nextReadyOrder = 0;
        long clock = 0;
        int sliceLimit = algorithm.usesQuantum() ? quantum : Integer.MAX_VALUE;
        PendingJob previous = null;
        long contextSwitches = 0;

        while (nextArrival < arrivals.size() || !ready.isEmpty()) {
            if (ready.isEmpty() && arrivals.get(nextArrival).job.arrival() > clock) {
                long resumeAt = arrivals.get(nextArrival).job.arrival();
                timeline.add(new Slice(null, clock, resumeAt));
                clock = resumeAt;
                previous = null;
            }
            while (nextArrival < arrivals.size() && arrivals.get(nextArrival).job.arrival() <= clock) {
                PendingJob arriving = arrivals.get(nextArrival++);
                arriving.readyOrder = nextReadyOrder++;
                ready.add(arriving);
                record(trace, arriving.job.arrival(), EventType.ARRIVED, arriving.job.id());
            }

            if (previous != null && ready.element() != previous) {
                contextSwitches++;
                if (contextSwitchCost > 0) {
                    long end = clock + contextSwitchCost;
                    timeline.add(new Slice(null, clock, end, SliceType.CONTEXT_SWITCH));
                    record(trace, clock, EventType.CONTEXT_SWITCH_STARTED, null);
                    clock = end;
                    // Admit arrivals during the switch before selecting the next process.
                    previous = null;
                    continue;
                }
            }

            PendingJob running = ready.remove();
            String id = running.job.id();
            if (running.firstDispatch == -1) {
                running.firstDispatch = clock;
            }
            record(trace, clock, EventType.DISPATCHED, id);
            long sliceEnd = clock + Math.min(running.remaining, sliceLimit - running.quantumUsed);
            long end = preemptionTime(algorithm, arrivals, nextArrival, running, clock, sliceEnd);
            timeline.add(new Slice(id, clock, end));
            int elapsed = (int) (end - clock);
            running.remaining -= elapsed;
            running.quantumUsed += elapsed;

            // Arrivals at the slice boundary join the queue before a preempted job.
            while (nextArrival < arrivals.size() && arrivals.get(nextArrival).job.arrival() <= end) {
                PendingJob arriving = arrivals.get(nextArrival++);
                arriving.readyOrder = nextReadyOrder++;
                ready.add(arriving);
                record(trace, arriving.job.arrival(), EventType.ARRIVED, arriving.job.id());
            }
            clock = end;
            previous = running;
            if (running.remaining == 0) {
                record(trace, clock, EventType.COMPLETED, id);
                long turnaround = clock - running.job.arrival();
                metrics.add(new Metrics(id, clock, turnaround, turnaround - running.job.burst(),
                        running.firstDispatch - running.job.arrival()));
            } else if (running.quantumUsed == sliceLimit) {
                record(trace, clock, EventType.QUANTUM_EXPIRED, id);
                running.quantumUsed = 0;
                running.readyOrder = nextReadyOrder++;
                ready.add(running);
            } else {
                record(trace, clock, EventType.PREEMPTED, id);
                ready.add(running);
            }
        }
        return new Result(timeline, trace, metrics, contextSwitches, contextSwitches * contextSwitchCost);
    }

    private static long preemptionTime(Algorithm algorithm, List<PendingJob> arrivals, int nextArrival,
                                       PendingJob running, long start, long end) {
        if (!algorithm.preemptsOnArrival()) {
            return end;
        }
        for (int i = nextArrival; i < arrivals.size(); i++) {
            Job arriving = arrivals.get(i).job;
            long time = arriving.arrival();
            if (time >= end) {
                break;
            }
            boolean outranksRunning = algorithm == Algorithm.SRTF
                    ? arriving.burst() < running.remaining - (time - start)
                    : arriving.queue() < running.job.queue();
            if (outranksRunning) {
                return time;
            }
        }
        return end;
    }

    private static void record(List<Event> trace, long time, EventType type, String id) {
        trace.add(new Event(trace.size(), time, type, id));
    }

    public record Job(String id, int arrival, int burst, int priority, int queue) {
        public Job(String id, int arrival, int burst) {
            this(id, arrival, burst, 0, 0);
        }

        public Job {
            if (id == null || id.isBlank() || arrival < 0 || burst <= 0) {
                throw new IllegalArgumentException("A process needs an ID, nonnegative arrival, and positive burst");
            }
            if (priority < 0 || queue < 0) {
                throw new IllegalArgumentException("Priority and queue must be nonnegative");
            }
        }
    }

    public enum SliceType {
        CPU, IDLE, CONTEXT_SWITCH
    }

    public record Slice(String processId, long start, long end, SliceType type) {
        public Slice(String processId, long start, long end) {
            this(processId, start, end, processId == null ? SliceType.IDLE : SliceType.CPU);
        }
    }

    public enum EventType {
        ARRIVED, DISPATCHED, QUANTUM_EXPIRED, PREEMPTED, COMPLETED, CONTEXT_SWITCH_STARTED
    }

    public record Event(int sequence, long time, EventType type, String processId) {}

    public record Metrics(String processId, long completion, long turnaround, long waiting, long response) {}

    public record Result(List<Slice> timeline, List<Event> trace, List<Metrics> metrics,
                         long contextSwitches, long contextSwitchTime) {
        public Result {
            timeline = List.copyOf(timeline);
            trace = List.copyOf(trace);
            metrics = List.copyOf(metrics);
        }
    }

    private static final class PendingJob {
        private final Job job;
        private int remaining;
        private int quantumUsed;
        private long readyOrder;
        private long firstDispatch = -1;

        private PendingJob(Job job) {
            this.job = job;
            remaining = job.burst();
        }
    }
}
