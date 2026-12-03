package movies.spring.data.neo4j.recommendations;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class RecommendationPropertiesTest {

    @Test
    void supplies_safe_defaults_and_normalized_ranking_weights() {
        var properties = new RecommendationProperties(0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

        assertThat(properties.candidatePoolSize()).isEqualTo(120);
        assertThat(properties.channelLimit()).isEqualTo(50);
        assertThat(properties.directorRoleWeight()).isGreaterThan(properties.writerRoleWeight());
        assertThat(properties.writerRoleWeight()).isGreaterThan(properties.actorRoleWeight());
        assertThat(properties.normalizedContentWeight()
                + properties.normalizedCollaborativeWeight()
                + properties.normalizedKnowledgeWeight()
                + properties.normalizedPopularityWeight()).isEqualTo(1.0);
    }

    @Test
    void clamps_candidate_limits_and_normalizes_custom_weights() {
        var properties = new RecommendationProperties(
                2, 1, 1, 0.5,
                1.2, 0.8, 0.4,
                0.75, 5000, 1
        );

        assertThat(properties.candidatePoolSize()).isEqualTo(500);
        assertThat(properties.channelLimit()).isEqualTo(10);
        assertThat(properties.normalizedContentWeight()).isCloseTo(2.0 / 4.5, within(0.00001));
        assertThat(properties.diversityLambda()).isEqualTo(0.75);
    }
}
