package movies.spring.data.neo4j.users;

import java.util.List;

public record UserProfileDto(long userId, String username, long ratingCount, double averageScore,
							 long highRatingCount, long voteCount, List<FavoriteGenreDto> favoriteGenres,
							 List<RatingHistoryDto> recentRatings, List<VoteHistoryDto> votes) {
}
