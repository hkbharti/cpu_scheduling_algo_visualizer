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

**Guided experiments** loads and runs one of three preset comparisons. Try the FCFS convoy effect, SRTF preemption, or Multilevel Queue interruption, then use the checkpoint controls to jump between the events that explain each result. The usual replay controls still let you step through individual events.

With **Round Robin** selected, enable **Compare Round Robin quanta 1, 2, and 4** and run the comparison. Each setting gets its own Gantt chart, metrics, and trace on the same workload. Set **Context-switch cost** above zero to see the overhead as separate Gantt intervals and compare the switch count and overhead in ticks for each run. Select the quantum by name in **Trace replay**. Guided experiments reset the cost to zero so their checkpoint times match the walkthrough.

Check [application health](http://localhost:8081/actuator/health). The response should report `UP`. Set the `PORT` environment variable to override port 8081.

## Save and share a workload

Use **Export JSON** to download the current form as `cpu-scheduling-workload.json`. The file uses the same request shape as the [simulation API](#compare-policies-via-the-api), including processes, selected policies, any active quanta, and the shared context-switch cost. The Round Robin comparison is saved as three policy configurations with quanta 1, 2, and 4.

Use **Import JSON** to restore a file, then select **Compare schedules** when ready. The editor supports a single Round Robin quantum or the full 1, 2, and 4 comparison, and one configuration per other policy. An invalid import leaves the current workload and settings in place.

## Scheduling engine

The engine simulates one CPU with one CPU burst per process. The shared context-switch cost defaults to zero and is charged when the CPU passes directly from one process to another. The first dispatch, dispatches after an idle gap, and consecutive slices of the same process incur no cost. Arrivals during a switch enter the queue before the scheduler selects the next process.

Simultaneous arrivals enter in workload order. Equal ranks use ready order, which a preempted process keeps until a quantum expires. At a slice boundary, arrivals enter the ready queue before a process whose quantum expires is requeued. A process that finishes exactly at the quantum boundary completes normally.

| Policy | Dispatch and preemption rules |
| --- | --- |
| FCFS | Runs the earliest ready process to completion. |
| Round Robin | Runs the first ready process for up to one quantum. On expiration, moves it to the back of the ready queue. |
| SJF | Runs the ready process with the shortest CPU burst to completion. |
| SRTF | Runs the ready process with the shortest remaining burst. An arrival preempts only if its burst is strictly shorter than the running process's remaining time. |
| Priority | Runs the ready process with the lowest priority number to completion. |
| Multilevel Queue | Selects the lowest-numbered nonempty queue. Each queue uses Round Robin with the same configured quantum. A higher-priority queue arrival interrupts a lower queue immediately. The interrupted process keeps its ready order and unused quantum. Processes stay in their assigned queues. |

Each result includes timeline intervals (`[start, end)`), per-process metrics, and an ordered event trace. The interval type is `CPU`, `IDLE`, or `CONTEXT_SWITCH`. Idle and switching intervals have a null process ID. Waiting, response, and turnaround use the actual dispatch and completion ticks, including any intervening overhead.

For replay, `ARRIVED` makes a process ready, `DISPATCHED` moves it to the CPU, `PREEMPTED` returns it to its policy's ready order, `QUANTUM_EXPIRED` requeues it at the back of its queue, and `COMPLETED` clears the CPU. `CONTEXT_SWITCH_STARTED` marks the start of an overhead interval that ends at the next dispatch. Use sequence numbers to step through events that share a timestamp.

For example, with zero switch cost, A arriving at 0 for 4 ticks, B arriving at 1 for 1 tick, and C arriving at 2 for 2 ticks, FCFS runs A from 0–4, B from 4–5, then C from 5–7. Round Robin with quantum 2 runs A from 0–2, B from 2–3, C from 3–5, then A from 5–7.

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

The response has a `results` array in policy request order. Each entry contains the policy settings, `timeline`, per-process `metrics`, workload `averages` for turnaround, waiting, and response, and an ordered `trace` for replay. In this example, the FCFS average response time is 2 ticks and the Round Robin average is 2/3 of a tick. To compare different quanta, add another `ROUND_ROBIN` configuration. To model overhead, add a nonnegative integer `contextSwitchCost` alongside `workload` and `policies`. Each result reports `contextSwitches` (including when the cost is zero) and `contextSwitchTime` in ticks.

Use `FCFS`, `ROUND_ROBIN`, `SJF`, `SRTF`, `PRIORITY`, or `MULTILEVEL_QUEUE` as the algorithm name. Each process may include nonnegative integer `priority` and `queue` fields, both defaulting to 0. Process IDs must be nonblank and unique. Arrival times are nonnegative integers and burst times are positive integers. Round Robin and Multilevel Queue require a positive integer `quantum`. Omit it for the other policies.

Each request accepts up to 1,000 processes and 10 policy configurations. The CPU slice budget is 10,000 across all runs. For each preemptive policy the API reserves room for one potential CPU slice split per distinct arrival time after the first. Invalid requests return HTTP 400 with field errors. A zero Round Robin quantum, for example, returns:

```json
{"errors":[{"field":"policies[1].quantum","message":"Quantum must be a positive integer"}]}
```

## Run with Docker

```sh
docker build --platform linux/amd64 -t cpu-scheduling-visualizer:local .
docker run --rm -p 127.0.0.1:8081:8081 cpu-scheduling-visualizer:local
```

Open the [visualizer](http://localhost:8081/). In a second terminal with Bash, curl, and Python 3 available, run `bash scripts/smoke-test.sh http://127.0.0.1:8081`. The smoke test checks Actuator health, the web page, and expected FCFS and Round Robin results for a known workload. The container runs as a non-root user and accepts Render's `PORT` environment variable.

## Jenkins and Render

Configure a Jenkins Multibranch Pipeline for this repository and include the `v2` branch. Provide an agent labeled `linux-docker` with Git, Java 21, Maven, Bash, curl, Python 3, and Docker with an accessible local Linux daemon that can build and run `linux/amd64` images. Jenkins needs Declarative Pipeline, Git, JUnit, and Credentials Binding support.

The pipeline always runs Maven verification, publishes JUnit results, builds the image, and smoke-tests an isolated container on a dynamically assigned localhost port. Publish and deploy actions are limited to `v2`.

| `RELEASE_ACTION` | Behavior after verification |
| --- | --- |
| `verify` (default) | Finish after the local container smoke test. No registry or Render credentials are required. |
| `publish` | Push the tested image to `ghcr.io/hkbharti/cpu-scheduling-visualizer`, tag it with the commit SHA and Jenkins build number, and archive its registry digest in `release-image.txt`. |
| `deploy` | Publish the image, deploy its digest to the specified Render service, wait for that deployment to go live, then smoke-test the public URL. |

To set up the first release:

1. Add the Jenkins username/password credential `ghcr-publisher` with a GitHub username and a GHCR token that can push to the package. Run `v2` with `RELEASE_ACTION=publish`.
2. Create an **Existing Image** web service in Render using the archived image digest. If the package is private, configure a registry credential with pull access in Render. Set the health check path to `/actuator/health`. [Render image-backed services](https://render.com/docs/deploying-an-image)
3. Add the Jenkins secret-text credential `render-api-key` with permission to read the service, trigger its deployments, and read their status. Run `v2` with `RELEASE_ACTION=deploy` and the service's `srv-…` ID in `RENDER_SERVICE_ID`. [Render deploy API](https://api-docs.render.com/reference/create-deploy)

Keep previous published digests available in GHCR so Render can roll back to a known image. [Render rollbacks](https://render.com/docs/rollbacks)
