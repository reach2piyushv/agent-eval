package ai.everywhere.agenteval.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** One input plus the assertions every trial must satisfy. */
public record TestCase(
        String id,
        String description,
        List<String> tags,
        Object input,
        Integer trials,
        Double passThreshold,
        @JsonProperty("assert") List<Assertion> assertions) {

    public TestCase {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("every case needs an 'id'");
        tags = tags == null ? List.of() : List.copyOf(tags);
        assertions = assertions == null ? List.of() : List.copyOf(assertions);
    }
}
