package com.sist.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sist.backend.dto.ReservationLockDto;
import com.sist.backend.repository.RoomReservationRepository;

@ExtendWith(MockitoExtension.class)
class ReservationLockServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private RoomReservationRepository roomReservationRepository;

    private ReservationLockService reservationLockService;
    private ObjectMapper objectMapper;
    private ConcurrentHashMap<String, String> inMemoryRedis;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        inMemoryRedis = new ConcurrentHashMap<>();
        reservationLockService = new ReservationLockService(
                redisTemplate,
                objectMapper,
                roomReservationRepository
        );

        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(inv -> inMemoryRedis.putIfAbsent(inv.getArgument(0), inv.getArgument(1)) == null);
        lenient().when(valueOperations.get(anyString()))
                .thenAnswer(inv -> inMemoryRedis.get(inv.getArgument(0)));
        lenient().when(redisTemplate.keys(anyString()))
                .thenAnswer(inv -> {
                    String pattern = inv.getArgument(0);
                    String prefix = pattern.endsWith("*") ? pattern.substring(0, pattern.length() - 1) : pattern;
                    Set<String> matched = new HashSet<>();
                    for (String k : inMemoryRedis.keySet()) {
                        if (k.startsWith(prefix)) {
                            matched.add(k);
                        }
                    }
                    return matched;
                });
    }

    @Test
    @DisplayName("동일 기간에 이미 확정된 DB 예약이 존재하면 락 생성을 거부한다")
    void createLock_existingDbReservation_rejected() {
        when(roomReservationRepository.existsActiveReservationInRange(
                101, "HOTEL_1", LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22)
        )).thenReturn(true);

        ReservationLockDto result = reservationLockService.createLock(
                1, "HOTEL_1", 101, "2026-12-20", "2026-12-22", null, "sess1", "tab1", null
        );

        assertThat(result.getSuccess()).isFalse();
        assertThat(result.getMessage()).contains("이미 예약 완료된 기간");
    }

    @Test
    @DisplayName("Redis에 날짜가 겹치는 기존 예약 락이 존재하면 새 락 생성을 거부한다")
    void createLock_overlappingRedisLock_rejected() throws Exception {
        when(roomReservationRepository.existsActiveReservationInRange(
                101, "HOTEL_1", LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 23)
        )).thenReturn(false);

        String existingKey = "lock:room:HOTEL_1:101:2026-12-20:2026-12-22";
        String existingPayload = objectMapper.writeValueAsString(Map.of(
                "checkIn", "2026-12-20",
                "checkOut", "2026-12-22",
                "customerIdx", 99
        ));
        inMemoryRedis.put(existingKey, existingPayload);

        ReservationLockDto result = reservationLockService.createLock(
                2, "HOTEL_1", 101, "2026-12-21", "2026-12-23", null, "sess2", "tab2", null
        );

        assertThat(result.getSuccess()).isFalse();
        assertThat(result.getMessage()).contains("이미 다른 사용자가 동일 기간에 예약 진행 중");
    }

    @Test
    @DisplayName("동시 10개 스레드가 같은 객실·날짜에 예약 락을 요청하면 정확히 1명만 성공한다")
    void createLock_concurrentSameRoom_onlyOneSucceeds() throws InterruptedException {
        when(roomReservationRepository.existsActiveReservationInRange(
                202, "HOTEL_2", LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 25)
        )).thenReturn(false);

        int threadCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);

        AtomicInteger successCount = new AtomicInteger();

        for (int i = 1; i <= threadCount; i++) {
            final int userIdx = i;
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    ReservationLockDto result = reservationLockService.createLock(
                            userIdx, "HOTEL_2", 202, "2026-12-24", "2026-12-25",
                            "lock-" + userIdx, "sess-" + userIdx, "tab-" + userIdx, null
                    );
                    if (Boolean.TRUE.equals(result.getSuccess())) {
                        successCount.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();
        doneLatch.await(5, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(successCount.get()).isEqualTo(1);
    }
}
