package movies.spring.data.neo4j.recommendations;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.recommendation")
public record RecommendationProperties(double contentWeight,
                                       double collaborativeWeight,
                                       double knowledgeWeight,
                                       double popularityWeight,
                                       double directorRoleWeight,
                                       double writerRoleWeight,
                                       double actorRoleWeight,
                                       double diversityLambda,
                                       int candidatePoolSize,
                                       int channelLimit) {

    public RecommendationProperties {
        if (contentWeight <= 0) contentWeight = 0.25;
        if (collaborativeWeight <= 0) collaborativeWeight = 0.25;
        if (knowledgeWeight <= 0) knowledgeWeight = 0.15;
        if (popularityWeight <= 0) popularityWeight = 0.35;
        if (directorRoleWeight <= 0) directorRoleWeight = 1.0;
        if (writerRoleWeight <= 0) writerRoleWeight = 0.7;
        if (actorRoleWeight <= 0) actorRoleWeight = 0.3;
        if (diversityLambda <= 0 || diversityLambda > 1) diversityLambda = 0.92;
        if (candidatePoolSize <= 0) candidatePoolSize = 120;
        if (channelLimit <= 0) channelLimit = 50;
        candidatePoolSize = Math.max(20, Math.min(candidatePoolSize, 500));
        channelLimit = Math.max(10, Math.min(channelLimit, candidatePoolSize));
    }

    double normalizedContentWeight() {
        return contentWeight / totalRankingWeight();
    }

    double normalizedCollaborativeWeight() {
        return collaborativeWeight / totalRankingWeight();
    }

    double normalizedKnowledgeWeight() {
        return knowledgeWeight / totalRankingWeight();
    }

    double normalizedPopularityWeight() {
        return popularityWeight / totalRankingWeight();
    }

    private double totalRankingWeight() {
        return contentWeight + collaborativeWeight + knowledgeWeight + popularityWeight;
    }
}
