/*
 * Copyright (c) "Neo4j"
 * Neo4j Sweden AB [https://neo4j.com]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package movies.spring.data.neo4j.movies;

import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;
import org.springframework.data.neo4j.core.schema.Relationship;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * @author Mark Angrish
 * @author Michael J. Simons
 */
@Node("Movie")
public class Movie {

	@Id
	private final Long movieId;

	private final String title;

	private final String tagline;

	private Integer released;

	private Long votes;

	private Double averageRating;

	private Long ratingCount;

	private String imdbId;

	private String tmdbId;

	@Relationship(type = "IN_GENRE", direction = Relationship.Direction.OUTGOING)
	private Set<Genre> genres = new LinkedHashSet<>();

	@Relationship(type = "HAS_TAG", direction = Relationship.Direction.OUTGOING)
	private Set<Tag> tags = new LinkedHashSet<>();

	public Movie(Long movieId, String title, String tagline) {
		this.movieId = movieId;
		this.title = title;
		this.tagline = tagline;
	}

	public Long getMovieId() {
		return movieId;
	}

	public String getTitle() {
		return title;
	}

	public String getTagline() {
		return tagline;
	}

	public Integer getReleased() {
		return released;
	}

	public Long getVotes() {
		return votes;
	}

	public Double getAverageRating() {
		return averageRating;
	}

	public Long getRatingCount() {
		return ratingCount;
	}

	public String getImdbId() {
		return imdbId;
	}

	public String getTmdbId() {
		return tmdbId;
	}

	public Set<Genre> getGenres() {
		return genres;
	}

	public Set<Tag> getTags() {
		return tags;
	}

	public void setReleased(Integer released) {
		this.released = released;
	}

	public void setVotes(Long votes) {
		this.votes = votes;
	}

	public void setAverageRating(Double averageRating) {
		this.averageRating = averageRating;
	}

	public void setRatingCount(Long ratingCount) {
		this.ratingCount = ratingCount;
	}

	public void setImdbId(String imdbId) {
		this.imdbId = imdbId;
	}

	public void setTmdbId(String tmdbId) {
		this.tmdbId = tmdbId;
	}
}
