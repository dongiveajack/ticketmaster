package com.ticketmaster.config;

import com.ticketmaster.model.entity.*;
import com.ticketmaster.model.enums.SeatStatus;
import com.ticketmaster.model.enums.SeatType;
import com.ticketmaster.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class DataSeeder implements CommandLineRunner {

    private final MovieRepository movieRepository;
    private final TheaterRepository theaterRepository;
    private final ScreenRepository screenRepository;
    private final SeatRepository seatRepository;
    private final ShowRepository showRepository;
    private final ShowSeatRepository showSeatRepository;

    @Override
    @Transactional
    public void run(String... args) throws Exception {
        if (movieRepository.count() > 0) {
            log.info("Data already seeded");
            return;
        }

        log.info("Seeding data...");

        // 1. Movies
        Movie movie1 = Movie.builder().title("Inception").description("A thief who steals corporate secrets through the use of dream-sharing technology.").durationMinutes(148).language("English").genre("Sci-Fi").rating(8.8).build();
        Movie movie2 = Movie.builder().title("The Dark Knight").description("When the menace known as the Joker wreaks havoc and chaos on the people of Gotham.").durationMinutes(152).language("English").genre("Action").rating(9.0).build();
        movieRepository.saveAll(List.of(movie1, movie2));

        // 2. Theaters & Screens
        Theater theater1 = Theater.builder().name("Regal Cinemas").city("New York").address("123 Broadway").build();
        theaterRepository.save(theater1);

        Screen screen1 = Screen.builder().theater(theater1).name("Screen 1").totalSeats(50).build();
        screenRepository.save(screen1);

        // 3. Seats (5 rows A-E, 10 columns)
        List<Seat> seats = new ArrayList<>();
        char[] rows = {'A', 'B', 'C', 'D', 'E'};
        for (char row : rows) {
            SeatType type = (row == 'A' || row == 'B') ? SeatType.REGULAR : (row == 'E' ? SeatType.VIP : SeatType.PREMIUM);
            for (int i = 1; i <= 10; i++) {
                seats.add(Seat.builder().screen(screen1).rowLabel(String.valueOf(row)).seatNumber(i).seatType(type).build());
            }
        }
        seatRepository.saveAll(seats);

        // 4. Shows
        Show show1 = Show.builder()
                .movie(movie1)
                .screen(screen1)
                .startTime(LocalDateTime.now().plusDays(1).withHour(18).withMinute(0))
                .endTime(LocalDateTime.now().plusDays(1).withHour(20).withMinute(30))
                .priceRegular(new BigDecimal("12.00"))
                .pricePremium(new BigDecimal("15.00"))
                .priceVip(new BigDecimal("20.00"))
                .build();
        showRepository.save(show1);

        // 5. Show Seats
        List<ShowSeat> showSeats = new ArrayList<>();
        for (Seat seat : seats) {
            showSeats.add(ShowSeat.builder().show(show1).seat(seat).status(SeatStatus.AVAILABLE).build());
        }
        showSeatRepository.saveAll(showSeats);

        log.info("Seeding completed successfully!");
    }
}
