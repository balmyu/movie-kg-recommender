package movies.spring.data.neo4j.api;

import movies.spring.data.neo4j.users.UserOptionDto;
import movies.spring.data.neo4j.users.UserProfileDto;
import movies.spring.data.neo4j.users.UserService;
import movies.spring.data.neo4j.users.RatingRequestDto;
import movies.spring.data.neo4j.users.RatingResultDto;
import movies.spring.data.neo4j.users.RatingStatusDto;
import movies.spring.data.neo4j.users.VoteResultDto;
import movies.spring.data.neo4j.users.VoteStatusDto;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/users")
class UserController {

	private final UserService userService;

	UserController(UserService userService) {
		this.userService = userService;
	}

	@GetMapping
	List<UserOptionDto> listUsers(@RequestParam(value = "limit", defaultValue = "1000") int limit) {
		return userService.listUsers(limit);
	}

	@GetMapping("/{userId}/profile")
	UserProfileDto profile(@PathVariable long userId) {
		var profile = userService.fetchProfile(userId);
		if (profile == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "用户不存在");
		}
		return profile;
	}

	@GetMapping("/{userId}/votes/{movieId}")
	VoteStatusDto voteStatus(@PathVariable long userId, @PathVariable long movieId) {
		var status = userService.fetchVoteStatus(userId, movieId);
		if (status == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "用户或电影不存在");
		}
		return status;
	}

	@PostMapping("/{userId}/votes/{movieId}")
	VoteResultDto vote(@PathVariable long userId, @PathVariable long movieId) {
		var result = userService.vote(userId, movieId);
		if (result == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "用户或电影不存在");
		}
		return result;
	}

	@GetMapping("/{userId}/ratings/{movieId}")
	RatingStatusDto ratingStatus(@PathVariable long userId, @PathVariable long movieId) {
		var status = userService.fetchRatingStatus(userId, movieId);
		if (status == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "用户或电影不存在");
		}
		return status;
	}

	@PutMapping("/{userId}/ratings/{movieId}")
	RatingResultDto rate(@PathVariable long userId, @PathVariable long movieId,
						 @RequestBody RatingRequestDto request) {
		try {
			var result = userService.rate(userId, movieId, request.score());
			if (result == null) {
				throw new ResponseStatusException(HttpStatus.NOT_FOUND, "用户或电影不存在");
			}
			return result;
		}
		catch (IllegalArgumentException exception) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
		}
	}
}
