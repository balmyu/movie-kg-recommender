package movies.spring.data.neo4j.recommendations;

public record EvaluationMetricsDto(int cutoff,
								   int evaluatedUsers,
								   double recallAtK,
								   double hitRateAtK,
								   double ndcgAtK,
								   double intraListDiversity,
								   double catalogCoverage,
								   int uniqueRecommendedMovies,
								   long catalogSize,
								   double popularityRecallAtK,
								   double popularityHitRateAtK,
								   double popularityNdcgAtK,
								   double ndcgLiftOverPopularity,
								   String protocol) {
}
