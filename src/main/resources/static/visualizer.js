"use strict";

const byId = (id) => document.getElementById(id);
const form = byId("workload-form");
const fields = byId("workload-fields");
const processes = byId("processes");
const policyPicker = byId("replay-policy");
const contextSwitchInput = byId("context-switch-cost");
const compareQuanta = byId("compare-rr-quanta");
const workloadFile = byId("workload-file");
const roundRobinQuanta = [1, 2, 4];
const example = [
    { id: "P1", arrival: 0, burst: 8, priority: 2, queue: 1 },
    { id: "P2", arrival: 1, burst: 3, priority: 1, queue: 0 },
    { id: "P3", arrival: 2, burst: 1, priority: 2, queue: 0 },
    { id: "P4", arrival: 3, burst: 2, priority: 0, queue: 1 },
];
const policyNames = {
    FCFS: "FCFS",
    ROUND_ROBIN: "Round Robin",
    SJF: "SJF",
    SRTF: "SRTF",
    PRIORITY: "Priority",
    MULTILEVEL_QUEUE: "Multilevel Queue",
};
const quantumInputs = { ROUND_ROBIN: byId("quantum"), MULTILEVEL_QUEUE: byId("mlq-quantum") };
const experimentButtons = document.querySelectorAll("[data-experiment]");
const experiments = {
    convoy: {
        title: "FCFS convoy effect",
        workload: [{ id: "A", arrival: 0, burst: 8 }, { id: "B", arrival: 1, burst: 2 }, { id: "C", arrival: 2, burst: 1 }],
        policies: ["FCFS", "ROUND_ROBIN"],
        checkpoints: [
            {
                algorithm: "FCFS", type: "ARRIVED", processId: "C", time: 2,
                note: "At tick 2 under FCFS, A is still running. B and C are both ready, but FCFS lets A finish its full burst.",
            },
            {
                algorithm: "FCFS", type: "DISPATCHED", processId: "B", time: 8,
                note: "B finally starts at tick 8. It arrived at tick 1, so its response time is 7 ticks even though its own burst is only 2 ticks.",
            },
            {
                algorithm: "ROUND_ROBIN", type: "DISPATCHED", processId: "B", time: 2,
                note: "With a quantum of 2, Round Robin starts B at tick 2. Compare B’s 1-tick response here with its 7-tick response under FCFS.",
            },
        ],
    },
    shorter: {
        title: "SRTF preemption",
        workload: [{ id: "A", arrival: 0, burst: 8 }, { id: "B", arrival: 2, burst: 2 }, { id: "C", arrival: 3, burst: 2 }],
        policies: ["SJF", "SRTF"],
        checkpoints: [
            {
                algorithm: "SJF", type: "ARRIVED", processId: "B", time: 2,
                note: "B arrives with a 2-tick burst. SJF is nonpreemptive, so A keeps the CPU even though it has 6 ticks left.",
            },
            {
                algorithm: "SRTF", type: "PREEMPTED", processId: "A", time: 2,
                note: "SRTF interrupts A at the same tick because B needs 2 ticks and A still needs 6. Step forward one replay event to see B take the CPU.",
            },
            {
                algorithm: "SRTF", type: "DISPATCHED", processId: "A", time: 6,
                note: "After B and C finish, A resumes at tick 6. It still needs 6 ticks because it already ran for 2 before the interruption.",
            },
        ],
    },
    queues: {
        title: "Multilevel Queue interruption",
        workload: [{ id: "A", arrival: 0, burst: 7, queue: 1 }, { id: "B", arrival: 1, burst: 2, queue: 0 },
            { id: "C", arrival: 2, burst: 2, queue: 1 }],
        policies: ["ROUND_ROBIN", "MULTILEVEL_QUEUE"],
        quantum: 3,
        checkpoints: [
            {
                algorithm: "ROUND_ROBIN", type: "ARRIVED", processId: "B", time: 1,
                note: "B arrives at tick 1. Round Robin ignores queue assignments, so A keeps running until its quantum expires at tick 3.",
            },
            {
                algorithm: "MULTILEVEL_QUEUE", type: "PREEMPTED", processId: "A", time: 1,
                note: "Multilevel Queue interrupts A immediately because B belongs to queue 0, which ranks above A’s queue 1. A has used only 1 tick of its 3-tick quantum.",
            },
            {
                algorithm: "MULTILEVEL_QUEUE", type: "QUANTUM_EXPIRED", processId: "A", time: 5,
                note: "A resumes at tick 3 and uses the 2 ticks left in its quantum. At tick 5 it moves behind C in queue 1. Step forward to see C run.",
            },
        ],
    },
};
const colors = ["#a1d8cd", "#bdd5f8", "#f4ce8e", "#d7c4ef", "#f3bdb9", "#cbdc9f"];
const formatAverage = new Intl.NumberFormat(undefined, { maximumFractionDigits: 2 });
let results = [];
let comparedWorkload = [];
let cursors = [];
let duration = 0;
let step = 0;
let activeExperiment = null;
let checkpointIndex = 0;

function element(tag, text = "", className = "") {
    const node = document.createElement(tag);
    node.textContent = text;
    node.className = className;
    return node;
}

function addProcess(process) {
    const row = byId("process-template").content.firstElementChild.cloneNode(true);
    for (const input of row.querySelectorAll("input")) {
        input.value = process[input.dataset.field] ?? 0;
    }
    row.querySelector(".remove").addEventListener("click", () => {
        const neighbor = row.nextElementSibling ?? row.previousElementSibling;
        row.remove();
        updateRowLabels();
        neighbor?.querySelector("input").focus();
        markWorkloadEdited();
    });
    processes.append(row);
    return row;
}

function updateRowLabels() {
    const labels = { id: "ID", arrival: "arrival time", burst: "burst time", priority: "priority", queue: "queue" };
    Array.from(processes.children).forEach((row, index) => {
        for (const input of row.querySelectorAll("input")) {
            input.setAttribute("aria-label", `Process ${index + 1} ${labels[input.dataset.field]}`);
        }
        const remove = row.querySelector(".remove");
        remove.setAttribute("aria-label", `Remove process ${index + 1}`);
        remove.disabled = processes.children.length === 1;
    });
    byId("add-process").disabled = processes.children.length >= 1000;
}

function loadWorkload(workload, quantum = 2) {
    processes.replaceChildren();
    workload.forEach(addProcess);
    updateRowLabels();
    for (const input of Object.values(quantumInputs)) input.value = quantum;
}

function markWorkloadEdited() {
    activeExperiment = null;
    byId("experiment-walkthrough").hidden = true;
    byId("request-errors").hidden = true;
    byId("request-status").textContent = results.length
        ? "Workload edited. Compare again to update the results."
        : "";
}

function showCheckpoint(index) {
    const checkpoint = activeExperiment.checkpoints[index];
    const policyIndex = results.findIndex(({ policy }) => policy.algorithm === checkpoint.algorithm);
    const eventIndex = results[policyIndex]?.trace.findIndex((event) =>
        event.type === checkpoint.type && event.processId === checkpoint.processId && event.time === checkpoint.time,
    );
    if (eventIndex == null || eventIndex < 0) {
        showErrors(["A guided checkpoint is unavailable. You can still explore the comparison with the replay controls."]);
        byId("experiment-walkthrough").hidden = true;
        return;
    }
    checkpointIndex = index;
    const count = activeExperiment.checkpoints.length;
    byId("experiment-title").textContent = activeExperiment.title;
    byId("checkpoint-count").textContent = `Checkpoint ${index + 1} of ${count}`;
    byId("checkpoint-note").textContent = checkpoint.note;
    byId("previous-checkpoint").disabled = index === 0;
    byId("next-checkpoint").disabled = index === count - 1;
    byId("experiment-walkthrough").hidden = false;
    policyPicker.value = policyIndex;
    step = eventIndex + 1;
    renderReplay();
}

function policyName(policy) {
    return policyNames[policy.algorithm];
}

function makeTable(headers, rows) {
    const table = element("table");
    const header = table.createTHead().insertRow();
    for (const name of headers) {
        const cell = element("th", name);
        cell.scope = "col";
        header.append(cell);
    }
    const body = table.createTBody();
    for (const [label, ...values] of rows) {
        const row = body.insertRow();
        const cell = element("th", label);
        cell.scope = "row";
        row.append(cell);
        for (const value of values) row.insertCell().textContent = value;
    }
    const wrapper = element("div", "", "table-scroll");
    wrapper.append(table);
    return wrapper;
}

function tableDetails(label, buildTable) {
    const details = element("details");
    details.append(element("summary", label));
    details.addEventListener("toggle", () => {
        if (details.open && details.children.length === 1) details.append(buildTable());
    });
    return details;
}

function sliceLabel(slice) {
    return slice.type === "CONTEXT_SWITCH" ? "Context switch" : (slice.processId ?? "Idle");
}

function makePolicyCard(result, processColors) {
    const title = element("div", "", "policy-title");
    title.append(element("h3", policyName(result.policy)));
    if (result.policy.quantum != null) {
        title.append(element("span", `Quantum ${result.policy.quantum}`, "muted"));
    }

    const track = element("div", "", "track");
    track.setAttribute("aria-hidden", "true");
    for (const slice of result.timeline) {
        const name = sliceLabel(slice);
        const switching = slice.type === "CONTEXT_SWITCH";
        const width = (slice.end - slice.start) / duration * 100;
        const style = switching ? "slice context-switch" : (slice.processId === null ? "slice idle" : "slice");
        const block = element("span", width >= 7 ? (switching ? "Switch" : name) : "", style);
        block.style.flex = `0 0 ${width}%`;
        if (slice.processId !== null) block.style.backgroundColor = processColors.get(slice.processId);
        block.title = `${name} · ${slice.start}–${slice.end}`;
        track.append(block);
    }
    const cursor = element("span", "", "cursor");
    cursor.setAttribute("aria-hidden", "true");
    cursors.push(cursor);
    const trackWrap = element("div", "", "track-wrap");
    trackWrap.append(track, cursor);
    const axis = element("div", "", "axis");
    axis.append(element("span", "0"));
    if (duration > 1 && duration % 2 === 0) {
        axis.append(element("span", String(duration / 2)));
    }
    axis.append(element("span", String(duration)));

    const averages = element("dl", "", "averages");
    averages.setAttribute("aria-label", "Average times in ticks");
    for (const [key, label] of [["waiting", "Avg. wait"], ["response", "Avg. response"], ["turnaround", "Avg. turnaround"]]) {
        const item = element("div");
        item.append(element("dt", label), element("dd", formatAverage.format(result.averages[key])));
        averages.append(item);
    }

    const metrics = tableDetails("Per-process metrics", () => makeTable(
        ["Process", "Finish", "Wait", "Response", "Turnaround"],
        result.metrics.map((row) => [row.processId, row.completion, row.waiting, row.response, row.turnaround]),
    ));
    const intervals = tableDetails("Timeline intervals", () => makeTable(
        ["Activity", "Start", "End"],
        result.timeline.map((slice) => [sliceLabel(slice), slice.start, slice.end]),
    ));
    const switching = element("p",
        `Switches: ${result.contextSwitches} · Overhead: ${result.contextSwitchTime} ticks`, "switch-summary");
    const card = element("article", "", "policy-card");
    const guide = element("a", `About ${policyName(result.policy)} ↗`, "policy-guide");
    guide.href = `#guide-${result.policy.algorithm.toLowerCase()}`;
    card.append(title, trackWrap, axis, averages, switching, metrics, intervals, guide);
    return card;
}

function renderComparison(workload) {
    comparedWorkload = workload;
    const processColors = new Map(workload.map(({ id }, index) => [id, colors[index % colors.length]]));
    duration = Math.max(...results.map(({ timeline }) => timeline.at(-1).end));
    cursors = [];
    const hasQuantumComparison = results.filter(({ policy }) => policy.algorithm === "ROUND_ROBIN").length > 1;
    const charts = byId("charts");
    charts.classList.toggle("quantum-results", hasQuantumComparison);
    charts.replaceChildren(...results.map((result) => makePolicyCard(result, processColors)));

    const entries = [...processColors].map(([id, color]) => legendEntry(id, color));
    if (results.some(({ timeline }) => timeline.some(({ type }) => type === "IDLE"))) {
        entries.push(legendEntry("Idle", null, "idle"));
    }
    if (results.some(({ timeline }) => timeline.some(({ type }) => type === "CONTEXT_SWITCH"))) {
        entries.push(legendEntry("Context switch", null, "context-switch"));
    }
    byId("legend").replaceChildren(...entries);
    policyPicker.replaceChildren(...results.map(({ policy }, index) => {
        const label = hasQuantumComparison && policy.algorithm === "ROUND_ROBIN"
            ? `${policyName(policy)} · Quantum ${policy.quantum}`
            : policyName(policy);
        const option = element("option", label);
        option.value = index;
        return option;
    }));
    byId("empty-results").hidden = true;
    byId("results").hidden = false;
    step = 0;
    renderReplay();
}

function legendEntry(label, color, style = "") {
    const item = element("li");
    const swatch = element("span", "", `swatch ${style}`);
    if (color) swatch.style.backgroundColor = color;
    item.append(swatch, element("span", label));
    return item;
}

function renderReplay() {
    const policyIndex = Number(policyPicker.value);
    const { trace, policy } = results[policyIndex];
    const jobs = new Map(comparedWorkload.map((job) => [job.id, { ...job, remaining: job.burst }]));
    const ready = new Map();
    const completed = [];
    let running = null;
    let switching = false;
    let dispatchedAt = 0;
    let description = "Before the first event. Step forward to see how the scheduler handles arrivals.";
    for (let i = 0; i < step; i++) {
        const { type, time, processId } = trace[i];
        const job = jobs.get(processId);
        switch (type) {
            case "ARRIVED":
                job.readyOrder = i;
                ready.set(processId, job);
                description = `${processId} arrived and joined the ready queue.`;
                break;
            case "DISPATCHED":
                switching = false;
                ready.delete(processId);
                running = processId;
                dispatchedAt = time;
                description = `${processId} started running from the front of the ready queue.`;
                break;
            case "QUANTUM_EXPIRED":
                running = null;
                job.remaining -= time - dispatchedAt;
                job.readyOrder = i;
                ready.set(processId, job);
                description = `${processId} used its quantum and moved to the back of the ready queue.`;
                break;
            case "PREEMPTED":
                running = null;
                job.remaining -= time - dispatchedAt;
                ready.set(processId, job);
                description = policy.algorithm === "SRTF"
                    ? `${processId} yielded to a process with less CPU time remaining.`
                    : `${processId} yielded to a higher-priority queue and kept its remaining quantum.`;
                break;
            case "COMPLETED":
                running = null;
                completed.push(processId);
                description = `${processId} finished its CPU burst.`;
                break;
            case "CONTEXT_SWITCH_STARTED":
                switching = true;
                description = "A context switch began. Arrivals can join the ready queue while the CPU switches.";
                break;
        }
    }
    const event = trace[step - 1];
    const time = event?.time ?? 0;
    byId("step-count").textContent = `Step ${step} of ${trace.length}`;
    const progress = byId("replay-progress");
    progress.max = trace.length;
    progress.value = step;
    byId("event-time").textContent = `Tick ${time}`;
    byId("event-description").textContent = description;
    byId("running").textContent = switching ? "Switching" : (running ?? "None");
    const rankField = { SJF: "remaining", SRTF: "remaining", PRIORITY: "priority", MULTILEVEL_QUEUE: "queue" }[policy.algorithm];
    const readyIds = [...ready.values()]
        .sort((first, second) => (first[rankField] ?? 0) - (second[rankField] ?? 0) || first.readyOrder - second.readyOrder)
        .map(({ id }) => id);
    byId("ready").textContent = readyIds.join(" → ") || "Empty";
    byId("completed").textContent = completed.join(", ") || "None";
    byId("reset-replay").disabled = step === 0;
    byId("previous-event").disabled = step === 0;
    byId("next-event").disabled = step === trace.length;
    cursors.forEach((cursor, index) => {
        cursor.hidden = index !== policyIndex || step === 0;
        cursor.style.left = `${time / duration * 100}%`;
    });
}

function showErrors(messages) {
    const errors = byId("request-errors");
    errors.replaceChildren(...messages.map((message) => element("li", message)));
    errors.hidden = false;
}

function selectedPolicies() {
    return Array.from(form.querySelectorAll('input[name="policy"]:checked'), (input) => input.value);
}

function selectPolicies(algorithms) {
    for (const input of form.querySelectorAll('input[name="policy"]')) {
        input.checked = algorithms.includes(input.value);
    }
    updateQuantumFields();
}

function updateQuantumFields() {
    const selected = selectedPolicies();
    compareQuanta.disabled = !selected.includes("ROUND_ROBIN");
    byId("rr-comparison-row").hidden = compareQuanta.disabled;
    for (const [algorithm, input] of Object.entries(quantumInputs)) {
        input.disabled = !selected.includes(algorithm) || (algorithm === "ROUND_ROBIN" && compareQuanta.checked);
        input.parentElement.hidden = input.disabled;
    }
}

function readConfiguration() {
    const workload = Array.from(processes.children, (row) => ({
        id: row.querySelector('[data-field="id"]').value.trim(),
        arrival: row.querySelector('[data-field="arrival"]').valueAsNumber,
        burst: row.querySelector('[data-field="burst"]').valueAsNumber,
        priority: row.querySelector('[data-field="priority"]').valueAsNumber,
        queue: row.querySelector('[data-field="queue"]').valueAsNumber,
    }));
    const compareRoundRobin = compareQuanta.checked && !compareQuanta.disabled;
    const policies = compareRoundRobin
        ? roundRobinQuanta.map((quantum) => ({ algorithm: "ROUND_ROBIN", quantum }))
        : [];
    const singleRuns = selectedPolicies().filter((algorithm) => !compareRoundRobin || algorithm !== "ROUND_ROBIN");
    for (const algorithm of singleRuns) {
        const input = quantumInputs[algorithm];
        policies.push(input ? { algorithm, quantum: input.valueAsNumber } : { algorithm });
    }
    return { workload, policies, contextSwitchCost: contextSwitchInput.valueAsNumber };
}

function checkInteger(value, label, minimum = 0) {
    if (!Number.isInteger(value) || value < minimum || value > 2147483647) {
        throw new Error(`${label} must be an integer from ${minimum} to 2147483647.`);
    }
    return value;
}

function validateConfiguration(configuration) {
    const { workload, policies, contextSwitchCost } = configuration ?? {};
    if (!Array.isArray(workload) || workload.length < 1 || workload.length > 1000) {
        throw new Error("Provide a workload with 1 to 1,000 processes.");
    }
    const ids = new Set();
    const jobs = workload.map((process, index) => {
        const label = `Process ${index + 1}`;
        const id = typeof process?.id === "string" ? process.id.trim() : "";
        if (!id || /[\r\n]/.test(id) || ids.has(id)) {
            throw new Error(`${label} needs a unique, nonblank ID on one line.`);
        }
        ids.add(id);
        return {
            id,
            arrival: checkInteger(process.arrival, `${label} arrival`),
            burst: checkInteger(process.burst, `${label} burst`, 1),
            priority: checkInteger(process.priority ?? 0, `${label} priority`),
            queue: checkInteger(process.queue ?? 0, `${label} queue`),
        };
    });
    if (!Array.isArray(policies) || policies.length < 1 || policies.length > 10) {
        throw new Error("Provide 1 to 10 policy configurations.");
    }
    const algorithms = new Set();
    const quanta = [];
    let queueQuantum = 2;
    for (const policy of policies) {
        const algorithm = policy?.algorithm;
        if (typeof algorithm !== "string" || !Object.hasOwn(policyNames, algorithm)) {
            throw new Error("The file contains an unrecognized scheduling policy.");
        }
        if (algorithm === "ROUND_ROBIN") {
            quanta.push(checkInteger(policy.quantum, "Round Robin quantum", 1));
        } else {
            if (algorithms.has(algorithm)) {
                throw new Error(`Provide only one ${policyNames[algorithm]} configuration.`);
            }
            if (algorithm === "MULTILEVEL_QUEUE") {
                queueQuantum = checkInteger(policy.quantum, "Multilevel Queue quantum", 1);
            } else if (policy.quantum != null) {
                throw new Error(`Omit quantum for ${policyNames[algorithm]}.`);
            }
        }
        algorithms.add(algorithm);
    }
    const compareRoundRobin = quanta.length > 1;
    if (compareRoundRobin && (quanta.length !== roundRobinQuanta.length
            || !roundRobinQuanta.every((quantum) => quanta.includes(quantum)))) {
        throw new Error("Use one Round Robin quantum or exactly the comparison set 1, 2, and 4.");
    }
    return {
        jobs, algorithms: [...algorithms], compareRoundRobin,
        roundRobinQuantum: compareRoundRobin ? 2 : (quanta[0] ?? 2),
        queueQuantum, cost: checkInteger(contextSwitchCost ?? 0, "Context-switch cost"),
    };
}

function setWorkloadBusy(busy) {
    fields.disabled = busy;
    for (const id of ["load-example", "import-workload", "export-workload"]) {
        byId(id).disabled = busy;
    }
    experimentButtons.forEach((button) => { button.disabled = busy; });
}

form.addEventListener("submit", async (event) => {
    event.preventDefault();
    if (fields.disabled) return;
    const configuration = readConfiguration();
    if (configuration.policies.length === 0) {
        showErrors(["Select at least one policy to compare."]);
        return;
    }
    byId("request-errors").hidden = true;
    byId("request-status").textContent = "Comparing schedules…";
    setWorkloadBusy(true);
    try {
        const response = await fetch("/api/v1/simulations", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(configuration),
            signal: AbortSignal.timeout(15000),
        });
        const body = await response.json();
        if (response.ok) {
            results = body.results;
            renderComparison(configuration.workload);
            byId("request-status").textContent = "Comparison ready.";
            if (activeExperiment) {
                showCheckpoint(0);
                const walkthrough = byId("experiment-walkthrough");
                if (!walkthrough.hidden) walkthrough.focus();
            }
        } else {
            const errors = body.errors?.map(({ field, message }) => `${field}: ${message}`);
            showErrors(errors ?? ["The comparison failed. Try again."]);
            byId("request-status").textContent = results.length ? "Showing the last successful comparison." : "";
        }
    } catch {
        showErrors(["Could not load a comparison. Check the server and try again."]);
        byId("request-status").textContent = results.length ? "Showing the last successful comparison." : "";
    } finally {
        setWorkloadBusy(false);
    }
});

byId("import-workload").addEventListener("click", () => workloadFile.click());
workloadFile.addEventListener("change", async () => {
    const file = workloadFile.files[0];
    workloadFile.value = "";
    if (!file || fields.disabled) return;
    setWorkloadBusy(true);
    try {
        const imported = validateConfiguration(JSON.parse(await file.text()));
        loadWorkload(imported.jobs, imported.roundRobinQuantum);
        byId("mlq-quantum").value = imported.queueQuantum;
        contextSwitchInput.value = imported.cost;
        compareQuanta.checked = imported.compareRoundRobin;
        selectPolicies(imported.algorithms);
        markWorkloadEdited();
        byId("request-status").textContent = "Workload imported. Select Compare schedules to run it.";
    } catch (error) {
        const message = error instanceof SyntaxError ? "The selected file does not contain valid JSON." : error.message;
        showErrors([`Import failed. ${message}`]);
    } finally {
        setWorkloadBusy(false);
    }
});

byId("export-workload").addEventListener("click", () => {
    try {
        const configuration = readConfiguration();
        validateConfiguration(configuration);
        const json = JSON.stringify(configuration, null, 2) + "\n";
        const url = URL.createObjectURL(new Blob([json], { type: "application/json" }));
        const link = element("a");
        link.href = url;
        link.download = "cpu-scheduling-workload.json";
        link.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
        byId("request-errors").hidden = true;
    } catch (error) {
        showErrors([`Export failed. ${error.message}`]);
    }
});

form.addEventListener("input", markWorkloadEdited);
form.addEventListener("change", updateQuantumFields);
byId("add-process").addEventListener("click", () => {
    const ids = new Set(Array.from(processes.querySelectorAll('[data-field="id"]'), (input) => input.value.trim()));
    let number = processes.children.length + 1;
    while (ids.has(`P${number}`)) number++;
    const row = addProcess({ id: `P${number}`, arrival: 0, burst: 1, priority: 0, queue: 0 });
    updateRowLabels();
    row.querySelector("input").focus();
    markWorkloadEdited();
});
byId("load-example").addEventListener("click", () => {
    loadWorkload(example);
    markWorkloadEdited();
});
for (const button of experimentButtons) {
    button.addEventListener("click", () => {
        markWorkloadEdited();
        activeExperiment = experiments[button.dataset.experiment];
        compareQuanta.checked = false;
        contextSwitchInput.value = 0;
        loadWorkload(activeExperiment.workload, activeExperiment.quantum);
        selectPolicies(activeExperiment.policies);
        byId("simulator").scrollIntoView();
        form.requestSubmit();
    });
}
byId("previous-checkpoint").addEventListener("click", () => showCheckpoint(checkpointIndex - 1));
byId("show-checkpoint").addEventListener("click", () => showCheckpoint(checkpointIndex));
byId("next-checkpoint").addEventListener("click", () => showCheckpoint(checkpointIndex + 1));
policyPicker.addEventListener("change", () => {
    step = 0;
    renderReplay();
});
byId("reset-replay").addEventListener("click", () => {
    step = 0;
    renderReplay();
});
byId("previous-event").addEventListener("click", () => {
    step--;
    renderReplay();
});
byId("next-event").addEventListener("click", () => {
    step++;
    renderReplay();
});

loadWorkload(example);
updateQuantumFields();
form.requestSubmit();
