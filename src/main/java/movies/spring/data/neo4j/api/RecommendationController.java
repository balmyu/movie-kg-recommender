package movies.spring.data.neo4j.api;

import movies.spring.data.neo4j.recommendations.EvaluationMetricsDto;
import movies.spring.data.neo4j.recommendations.RecommendationDto;
import movies.spring.data.neo4j.recommendations.RecommendationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
class RecommendationController {

	private final RecommendationService recommendationService;

	RecommendationController(RecommendationService recommendationService) {
		this.recommendationService = recommendationService;
	}

	@GetMapping("/users/{userId}/recommendations")
	List<RecommendationDto> recommendations(@PathVariable long userId,
											 @RequestParam(value = "limit", defaultValue = "12") int limit) {
		return recommendationService.recommend(userId, limit);
	}

	@GetMapping("/recommendations/metrics")
	EvaluationMetricsDto metrics(@RequestParam(value = "sample", defaultValue = "20") int sample,
								 @RequestParam(value = "k", defaultValue = "10") int cutoff,
								 @RequestParam(value = "refresh", defaultValue = "false") boolean refresh) {
		return recommendationService.evaluate(sample, cutoff, refresh);
	}
}
