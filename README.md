# CPU Scheduling Visualizer v2

A standalone Java 21 and Spring Boot project for comparing CPU scheduling policies and replaying their decisions.

## Run locally

With JDK 21 and Maven installed, run these commands from this directory.

```sh
mvn verify
mvn spring-boot:run
```

Open the [visualizer](http://localhost:8081/) to compare the example workload. Edit the processes, select which policies to compare, set the quanta for Round Robin and Multilevel Queue when selected, and choose **Compare schedules**. The Gantt charts use the same time scale. Expand **Per-process metrics** or **Timeline intervals** for exact values. In **Trace replay**, select a policy and step through its decisions to inspect the CPU and ready queue.

Use **How to use** for a walkthrough of the inputs and results, and **Algorithm guide** for dispatch rules, use cases, trade-offs, and worked examples for all six policies. Each result card links directly to its policy in the guide.

Check [application health](http://localhost:8081/actuator/health). The response should report `UP`. Set the `PORT` environment variable to override port 8081.

## Scheduling engine

The engine simulates one CPU with one CPU burst per process and zero context-switch cost. Simultaneous arrivals enter in workload order. Equal ranks use ready order, which a preempted process keeps until a quantum expires. At a slice boundary, arrivals enter the ready queue before a process whose quantum expires is requeued. A process that finishes exactly at the quantum boundary completes normally.

| Policy | Dispatch and preemption rules |
| --- | --- |
| FCFS | Runs the earliest ready process to completion. |
| Round Robin | Runs the first ready process for up to one quantum. On expiration, moves it to the back of the ready queue. |
| SJF | Runs the ready process with the shortest CPU burst to completion. |
| SRTF | Runs the ready process with the shortest remaining burst. An arrival preempts only if its burst is strictly shorter than the running process's remaining time. |
| Priority | Runs the ready process with the lowest priority number to completion. |
| Multilevel Queue | Selects the lowest-numbered nonempty queue. Each queue uses Round Robin with the same configured quantum. A higher-priority queue arrival interrupts a lower queue immediately. The interrupted process keeps its ready order and unused quantum. Processes stay in their assigned queues. |

Each result includes timeline intervals (`[start, end)`), per-process metrics, and an ordered event trace. For replay, `ARRIVED` makes a process ready, `DISPATCHED` moves it to the CPU, `PREEMPTED` returns it to its policy's ready order, `QUANTUM_EXPIRED` requeues it at the back of its queue, and `COMPLETED` clears the CPU. Use sequence numbers to step through events that share a timestamp. Idle periods are explicit intervals with a null process ID.

For example, with A arriving at 0 for 4 ticks, B arriving at 1 for 1 tick, and C arriving at 2 for 2 ticks, FCFS runs A from 0–4, B from 4–5, then C from 5–7. Round Robin with quantum 2 runs A from 0–2, B from 2–3, C from 3–5, then A from 5–7.

## Compare policies via the API

Send a JSON request to `POST /api/v1/simulations`. This PowerShell example compares FCFS and Round Robin on the same workload.

```powershell
$body = @'
{
  "workload": [
    {"id": "A", "arrival": 0, "burst": 4},
    {"id": "B", "arrival": 1, "burst": 1},
    {"id": "C", "arrival": 2, "burst": 2}
  ],
  "policies": [
    {"algorithm": "FCFS"},
    {"algorithm": "ROUND_ROBIN", "quantum": 2}
  ]
}
'@
Invoke-RestMethod -Method Post -Uri http://localhost:8081/api/v1/simulations `
    -ContentType application/json -Body $body | ConvertTo-Json -Depth 10
```

The response has a `results` array in policy request order. Each entry contains the policy settings, `timeline`, per-process `metrics`, workload `averages` for turnaround, waiting, and response, and an ordered `trace` for replay. In this example, the FCFS average response time is 2 ticks and the Round Robin average is 2/3 of a tick. To compare different quanta, add another `ROUND_ROBIN` configuration.

Use `FCFS`, `ROUND_ROBIN`, `SJF`, `SRTF`, `PRIORITY`, or `MULTILEVEL_QUEUE` as the algorithm name. Each process may include nonnegative integer `priority` and `queue` fields, both defaulting to 0. Process IDs must be nonblank and unique. Arrival times are nonnegative integers and burst times are positive integers. Round Robin and Multilevel Queue require a positive integer `quantum`. Omit it for the other policies.

Each request accepts up to 1,000 processes and 10 policy configurations. The CPU slice budget is 10,000 across all runs. For each preemptive policy the API reserves room for one potential CPU slice split per distinct arrival time after the first. Invalid requests return HTTP 400 with field errors. A zero Round Robin quantum, for example, returns:

```json
{"errors":[{"field":"policies[1].quantum","message":"Quantum must be a positive integer"}]}
```

## Build sequence

1. Bootstrap the Spring Boot application and verify its health endpoint.
2. Define scheduling rules and expected results for small workloads. Implement FCFS and Round Robin in plain Java with JUnit tests.
3. Return timelines, metrics, and ordered events for multiple policies through one API request.
4. Build the FCFS and Round Robin comparison view and trace replay.
5. Add SJF, SRTF, Priority, and Multilevel Queue.
6. Containerize the application and use Jenkins to verify, package, and deploy releases.
