# CPU Scheduling Visualizer v2

A standalone Java 21 and Spring Boot project for comparing CPU scheduling policies and replaying their decisions.

## Run locally

With JDK 21 and Maven installed, run these commands from this directory.

```sh
mvn verify
mvn spring-boot:run
```

Open the [visualizer](http://localhost:8081/) to compare the example workload. Edit the processes or Round Robin quantum and select **Compare schedules** to run it again. Both Gantt charts use the same time scale. Expand **Per-process metrics** or **Timeline intervals** for exact values. In **Trace replay**, select a policy and step through arrivals, dispatches, quantum expirations, and completions to inspect the CPU and ready queue.

Check [application health](http://localhost:8081/actuator/health). The response should report `UP`. Set the `PORT` environment variable to override port 8081.

## Scheduling engine

The first engine version simulates one CPU with one CPU burst per process and zero context-switch cost. FCFS dispatches in arrival order and runs each process to completion. Round Robin uses a FIFO ready queue and a positive quantum. Input order breaks arrival ties. Arrivals at a slice boundary enter the ready queue before a process whose quantum expires. A process that finishes exactly at the quantum boundary completes normally.

Each result includes timeline intervals (`[start, end)`), completion, turnaround, waiting, and response times per process, and an ordered event trace. For replay, start with an empty ready queue. `ARRIVED` adds a process to the tail, `DISPATCHED` moves the head to the CPU, `QUANTUM_EXPIRED` returns the running process to the tail, and `COMPLETED` clears the running process. Use sequence numbers to step through events that share a timestamp. Idle periods are explicit timeline intervals with a null process ID.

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

Process IDs must be nonblank and unique. Arrival times are nonnegative integers, and burst times and Round Robin quanta are positive integers. Omit quantum for FCFS. Each request accepts up to 1,000 processes, 10 policy configurations, and 10,000 CPU timeline slices across all runs. Invalid requests return HTTP 400 with field errors. A zero Round Robin quantum, for example, returns:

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
