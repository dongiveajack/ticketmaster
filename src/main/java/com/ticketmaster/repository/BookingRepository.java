package com.ticketmaster.repository;

import com.ticketmaster.model.entity.Booking;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface BookingRepository extends JpaRepository<Booking, Long> {
    
    @Query("SELECT b FROM Booking b LEFT JOIN FETCH b.bookingDetails bd LEFT JOIN FETCH bd.showSeat ss LEFT JOIN FETCH ss.seat WHERE b.id = :id")
    Optional<Booking> findByIdWithDetails(@Param("id") Long id);
}
