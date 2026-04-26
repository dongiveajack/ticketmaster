package com.ticketmaster.repository;

import com.ticketmaster.model.entity.ShowSeat;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ShowSeatRepository extends JpaRepository<ShowSeat, Long> {

    @Query("SELECT ss FROM ShowSeat ss JOIN FETCH ss.seat WHERE ss.show.id = :showId")
    List<ShowSeat> findByShowIdWithSeat(@Param("showId") Long showId);

    @Query("SELECT ss FROM ShowSeat ss JOIN FETCH ss.seat WHERE ss.id IN :ids AND ss.show.id = :showId")
    List<ShowSeat> findByIdInAndShowId(@Param("ids") List<Long> ids, @Param("showId") Long showId);

    /**
     * Pessimistic lock — used as a final safety net after Redis locks are acquired.
     * Prevents double-booking when the Redis hash is stale/expired.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT ss FROM ShowSeat ss JOIN FETCH ss.seat WHERE ss.id IN :ids AND ss.show.id = :showId")
    List<ShowSeat> findByIdInAndShowIdWithLock(@Param("ids") List<Long> ids, @Param("showId") Long showId);
}
