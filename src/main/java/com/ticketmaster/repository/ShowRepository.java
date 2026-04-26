package com.ticketmaster.repository;

import com.ticketmaster.model.entity.Show;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ShowRepository extends JpaRepository<Show, Long> {
    @Query("SELECT s FROM Show s JOIN FETCH s.screen sc JOIN FETCH sc.theater t WHERE s.movie.id = :movieId")
    List<Show> findByMovieIdWithScreenAndTheater(@Param("movieId") Long movieId);
}
