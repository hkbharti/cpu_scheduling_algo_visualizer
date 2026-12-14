package dev.hrishikesh.scheduler.api;

import dev.hrishikesh.scheduler.engine.SchedulingEngine;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Algorithm;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Event;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Job;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Metrics;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Result;
import dev.hrishikesh.scheduler.engine.SchedulingEngine.Slice;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

@RestController
public class SimulationController {
    private static final int MAX_PROCESSES = 1_000;
    private static final int MAX_POLICIES = 10;
    private static final int MAX_CPU_SLICES = 10_000;

    private final SchedulingEngine engine = new SchedulingEngine();

    @PostMapping("/api/v1/simulations")
    public ResponseEntity<?> compare(@RequestBody ComparisonRequest request) {
        List<FieldError> errors = new ArrayList<>();
        validateWorkload(request.workload(), errors);
        validatePolicies(request.policies(), errors);
        int contextSwitchCost = request.contextSwitchCost() == null ? 0 : request.contextSwitchCost();
        if (contextSwitchCost < 0) {
            errors.add(new FieldError("contextSwitchCost", "Context-switch cost must be a nonnegative integer"));
        }
        if (!errors.isEmpty()) {
            return invalidRequest(errors);
        }

        long slices = request.policies().stream()
                .mapToLong(policy -> countSlices(request.workload(), policy))
                .sum();
        if (slices > MAX_CPU_SLICES) {
            return invalidRequest(List.of(new FieldError("policies",
                    "Workload and policies must produce at most " + MAX_CPU_SLICES + " CPU slices in total")));
        }

        List<Job> jobs = request.workload().stream()
                .map(process -> new Job(process.id(), process.arrival(), process.burst(),
                        process.priority() == null ? 0 : process.priority(),
                        process.queue() == null ? 0 : process.queue()))
                .toList();
        List<PolicyResult> results = request.policies().stream()
                .map(policy -> simulate(jobs, policy, contextSwitchCost))
                .toList();
        return ResponseEntity.ok(new ComparisonResponse(results));
    }

    private static void validateWorkload(List<ProcessInput> workload, List<FieldError> errors) {
        if (workload == null || workload.isEmpty() || workload.size() > MAX_PROCESSES) {
            errors.add(new FieldError("workload", "Provide 1 to " + MAX_PROCESSES + " processes"));
            return;
        }
        var ids = new HashSet<String>();
        for (int i = 0; i < workload.size(); i++) {
            String field = "workload[" + i + "]";
            ProcessInput process = workload.get(i);
            if (process == null) {
                errors.add(new FieldError(field, "Provide a process"));
                continue;
            }
            if (process.id() == null || process.id().isBlank()) {
                errors.add(new FieldError(field + ".id", "Provide a nonblank process ID"));
            } else if (!ids.add(process.id())) {
                errors.add(new FieldError(field + ".id", "Process IDs must be unique"));
            }
            if (process.arrival() == null || process.arrival() < 0) {
                errors.add(new FieldError(field + ".arrival", "Arrival must be a nonnegative integer"));
            }
            if (process.burst() == null || process.burst() <= 0) {
                errors.add(new FieldError(field + ".burst", "Burst must be a positive integer"));
            }
            if (process.priority() != null && process.priority() < 0) {
                errors.add(new FieldError(field + ".priority", "Priority must be a nonnegative integer"));
            }
            if (process.queue() != null && process.queue() < 0) {
                errors.add(new FieldError(field + ".queue", "Queue must be a nonnegative integer"));
            }
        }
    }

    private static void validatePolicies(List<PolicyInput> policies, List<FieldError> errors) {
        if (policies == null || policies.isEmpty() || policies.size() > MAX_POLICIES) {
            errors.add(new FieldError("policies", "Provide 1 to " + MAX_POLICIES + " policy configurations"));
            return;
        }
        for (int i = 0; i < policies.size(); i++) {
            String field = "policies[" + i + "]";
            PolicyInput policy = policies.get(i);
            if (policy == null) {
                errors.add(new FieldError(field, "Provide a policy configuration"));
                continue;
            }
            Algorithm algorithm = Arrays.stream(Algorithm.values())
                    .filter(candidate -> candidate.name().equals(policy.algorithm()))
                    .findFirst().orElse(null);
            if (algorithm == null) {
                errors.add(new FieldError(field + ".algorithm",
                        "Use FCFS, ROUND_ROBIN, SJF, SRTF, PRIORITY, or MULTILEVEL_QUEUE"));
            } else if (algorithm.usesQuantum() && (policy.quantum() == null || policy.quantum() <= 0)) {
                errors.add(new FieldError(field + ".quantum", "Quantum must be a positive integer"));
            } else if (!algorithm.usesQuantum() && policy.quantum() != null) {
                errors.add(new FieldError(field + ".quantum", "Omit quantum for " + algorithm.name()));
            }
        }
    }

    private static long countSlices(List<ProcessInput> workload, PolicyInput policy) {
        long slices = workload.size();
        if (policy.quantum() != null) {
            long quantum = policy.quantum();
            slices = workload.stream().mapToLong(process -> (process.burst() + quantum - 1) / quantum).sum();
        }
        // Each distinct arrival timestamp after the first can split at most one CPU slice.
        if (Algorithm.valueOf(policy.algorithm()).preemptsOnArrival()) {
            slices += workload.stream().map(ProcessInput::arrival).distinct().count() - 1;
        }
        return slices;
    }

    private PolicyResult simulate(List<Job> jobs, PolicyInput policy, int contextSwitchCost) {
        Result result = engine.simulate(jobs, Algorithm.valueOf(policy.algorithm()),
                policy.quantum() == null ? Integer.MAX_VALUE : policy.quantum(), contextSwitchCost);
        List<Metrics> metrics = result.metrics();
        var averages = new Averages(
                metrics.stream().mapToLong(Metrics::turnaround).sum() / (double) metrics.size(),
                metrics.stream().mapToLong(Metrics::waiting).sum() / (double) metrics.size(),
                metrics.stream().mapToLong(Metrics::response).sum() / (double) metrics.size());
        return new PolicyResult(policy, result.timeline(), metrics, averages, result.trace(),
                result.contextSwitches(), result.contextSwitchTime());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> unreadableRequest() {
        return invalidRequest(List.of(new FieldError("body", "Provide JSON matching the simulation request")));
    }

    private static ResponseEntity<ErrorResponse> invalidRequest(List<FieldError> errors) {
        return ResponseEntity.badRequest().body(new ErrorResponse(errors));
    }

    public record ComparisonRequest(List<ProcessInput> workload, List<PolicyInput> policies,
                                    Integer contextSwitchCost) {}

    public record ProcessInput(String id, Integer arrival, Integer burst, Integer priority, Integer queue) {}

    public record PolicyInput(String algorithm, Integer quantum) {}

    public record ComparisonResponse(List<PolicyResult> results) {}

    public record PolicyResult(PolicyInput policy, List<Slice> timeline, List<Metrics> metrics,
                               Averages averages, List<Event> trace, long contextSwitches, long contextSwitchTime) {}

    public record Averages(double turnaround, double waiting, double response) {}

    public record ErrorResponse(List<FieldError> errors) {}

    public record FieldError(String field, String message) {}
}
