package dev.hrishikesh.scheduler.api;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SimulationControllerTest {
    @LocalServerPort
    private int port;

    @Test
    void comparesTheSameWorkloadInRequestOrderWithIndependentTraces() throws Exception {
        var response = post("""
                {
                  "workload": [{"id":"A","arrival":0,"burst":4},{"id":"B","arrival":1,"burst":1}],
                  "policies": [{"algorithm":"FCFS"},{"algorithm":"ROUND_ROBIN","quantum":2},
                               {"algorithm":"ROUND_ROBIN","quantum":1}]
                }
                """);

        assertThat(response.statusCode()).isEqualTo(200);
        var json = JsonPath.parse(response.body());
        assertThat(json.<String>read("$.results[0].policy.algorithm")).isEqualTo("FCFS");
        assertThat(json.<Integer>read("$.results[0].timeline[0].end")).isEqualTo(4);
        assertThat(json.<Integer>read("$.results[0].metrics[1].waiting")).isEqualTo(3);
        assertThat(json.<Double>read("$.results[0].averages.response")).isEqualTo(1.5);
        assertThat(json.<Integer>read("$.results[1].policy.quantum")).isEqualTo(2);
        assertThat(json.<String>read("$.results[1].timeline[1].processId")).isEqualTo("B");
        assertThat(json.<Double>read("$.results[1].averages.response")).isEqualTo(0.5);
        assertThat(json.<Integer>read("$.results[1].trace[0].sequence")).isZero();
        assertThat(json.<String>read("$.results[1].trace[3].type")).isEqualTo("QUANTUM_EXPIRED");
        assertThat(json.<Integer>read("$.results[2].policy.quantum")).isEqualTo(1);
        assertThat(json.<Integer>read("$.results[2].timeline[0].end")).isEqualTo(1);
    }

    @Test
    void reportsFieldErrorsForInvalidWorkloadAndPolicies() throws Exception {
        var response = post("""
                {
                  "workload": [{"id":"A","arrival":0,"burst":4},{"id":"A","burst":0}],
                  "policies": [{"algorithm":"ROUND_ROBIN","quantum":0},{"algorithm":"SRTF"}]
                }
                """);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JsonPath.parse(response.body()).<List<String>>read("$.errors[*].field"))
                .containsExactly("workload[1].id", "workload[1].arrival", "workload[1].burst",
                        "policies[0].quantum", "policies[1].algorithm");
    }

    @Test
    void rejectsFractionalTicks() throws Exception {
        var response = post("""
                {"workload":[{"id":"A","arrival":0.5,"burst":2}],"policies":[{"algorithm":"FCFS"}]}
                """);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JsonPath.parse(response.body()).<String>read("$.errors[0].field")).isEqualTo("body");
    }

    @Test
    void rejectsComparisonsThatWouldProduceTooManySlices() throws Exception {
        var response = post("""
                {"workload":[{"id":"A","arrival":0,"burst":2147483647}],
                 "policies":[{"algorithm":"ROUND_ROBIN","quantum":1}]}
                """);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JsonPath.parse(response.body()).<String>read("$.errors[0].field")).isEqualTo("policies");
    }

    private HttpResponse<String> post(String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/simulations"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
