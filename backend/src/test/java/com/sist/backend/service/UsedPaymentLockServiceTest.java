package com.sist.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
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
import com.sist.backend.dto.UsedPaymentLockDto;
import com.sist.backend.entity.UsedPay;
import com.sist.backend.entity.UsedTrade;
import com.sist.backend.repository.UsedPayRepository;
import com.sist.backend.repository.UsedTradeRepository;

@ExtendWith(MockitoExtension.class)
class UsedPaymentLockServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private UsedPayRepository usedPayRepository;

    @Mock
    private UsedTradeRepository usedTradeRepository;

    private UsedPaymentLockService usedPaymentLockService;
    private ConcurrentHashMap<String, String> inMemoryRedis;

    @BeforeEach
    void setUp() {
        inMemoryRedis = new ConcurrentHashMap<>();
        usedPaymentLockService = new UsedPaymentLockService(
                redisTemplate,
                new ObjectMapper(),
                usedPayRepository,
                usedTradeRepository
        );

        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(inv -> {
                    String key = inv.getArgument(0);
                    String val = inv.getArgument(1);
                    return inMemoryRedis.putIfAbsent(key, val) == null;
                });
        lenient().when(valueOperations.get(anyString()))
                .thenAnswer(inv -> inMemoryRedis.get(inv.getArgument(0)));
        lenient().when(redisTemplate.delete(anyString()))
                .thenAnswer(inv -> inMemoryRedis.remove(inv.getArgument(0)) != null);
    }

    @Test
    @DisplayName("동시 10개 스레드가 동일 거래 결제를 요청하면 정확히 1명만 Redis 락을 획득한다")
    void createLock_concurrentRequests_onlyOneAcquiresLock() throws InterruptedException {
        UsedTrade trade = new UsedTrade();
        trade.setUsedTradeIdx(100);
        trade.setStstus(0);

        when(usedPayRepository.findByPaymentKey("pay_key_concurrent")).thenReturn(Optional.empty());
        when(usedTradeRepository.findById(100)).thenReturn(Optional.of(trade));
        when(usedPayRepository.findByUsedTradeIdxOrderByCreatedAtDesc(100)).thenReturn(Collections.emptyList());

        int threadCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);

        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger failCount = new AtomicInteger();

        for (int i = 1; i <= threadCount; i++) {
            final int buyerIdx = i;
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    UsedPaymentLockDto result = usedPaymentLockService.createLock(
                            100, "pay_key_concurrent", "order_100", buyerIdx
                    );
                    if (Boolean.TRUE.equals(result.getSuccess())) {
                        successCount.incrementAndGet();
                    } else {
                        failCount.incrementAndGet();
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
        assertThat(failCount.get()).isEqualTo(threadCount - 1);
    }

    @Test
    @DisplayName("이미 DB에 처리된 paymentKey가 존재하면 락 생성을 차단한다")
    void createLock_alreadyProcessedPaymentKey_rejected() {
        UsedPay existingPay = new UsedPay();
        existingPay.setUsedPayIdx(55);
        when(usedPayRepository.findByPaymentKey("dup_key")).thenReturn(Optional.of(existingPay));

        UsedPaymentLockDto result = usedPaymentLockService.createLock(100, "dup_key", "order_1", 1);

        assertThat(result.getSuccess()).isFalse();
        assertThat(result.getMessage()).contains("이미 처리된 결제");
        assertThat(inMemoryRedis).isEmpty();
    }

    @Test
    @DisplayName("이미 완료된 거래(status=1)에 완료 결제가 존재하면 락 생성을 차단한다")
    void createLock_completedTradeWithCompletedPayment_rejected() {
        UsedTrade completedTrade = new UsedTrade();
        completedTrade.setUsedTradeIdx(200);
        completedTrade.setStstus(1);

        UsedPay completedPay = new UsedPay();
        completedPay.setStatus(1);

        when(usedPayRepository.findByPaymentKey("new_key")).thenReturn(Optional.empty());
        when(usedTradeRepository.findById(200)).thenReturn(Optional.of(completedTrade));
        when(usedPayRepository.findByUsedTradeIdxOrderByCreatedAtDesc(200)).thenReturn(List.of(completedPay));

        UsedPaymentLockDto result = usedPaymentLockService.createLock(200, "new_key", "order_200", 10);

        assertThat(result.getSuccess()).isFalse();
        assertThat(result.getMessage()).contains("이미 처리된 거래");
    }

    @Test
    @DisplayName("취소된 거래(status=2)라도 완료된 결제가 없으면 재결제 락 획득을 허용한다")
    void createLock_cancelledTradeWithoutCompletedPayment_allowed() {
        UsedTrade cancelledTrade = new UsedTrade();
        cancelledTrade.setUsedTradeIdx(300);
        cancelledTrade.setStstus(2);

        when(usedPayRepository.findByPaymentKey("retry_key")).thenReturn(Optional.empty());
        when(usedTradeRepository.findById(300)).thenReturn(Optional.of(cancelledTrade));
        when(usedPayRepository.findByUsedTradeIdxOrderByCreatedAtDesc(300)).thenReturn(Collections.emptyList());

        UsedPaymentLockDto result = usedPaymentLockService.createLock(300, "retry_key", "order_300", 20);

        assertThat(result.getSuccess()).isTrue();
        assertThat(result.getLockKey()).isEqualTo("lock:payment:key:retry_key");
    }

    @Test
    @DisplayName("락 소유자가 아닌 사용자는 결제 락을 해제할 수 없고, 소유자 본인만 해제할 수 있다")
    void releaseLock_enforcesOwnership() {
        UsedTrade trade = new UsedTrade();
        trade.setUsedTradeIdx(400);
        trade.setStstus(0);

        when(usedPayRepository.findByPaymentKey("owner_key")).thenReturn(Optional.empty());
        when(usedTradeRepository.findById(400)).thenReturn(Optional.of(trade));
        when(usedPayRepository.findByUsedTradeIdxOrderByCreatedAtDesc(400)).thenReturn(Collections.emptyList());

        UsedPaymentLockDto created = usedPaymentLockService.createLock(400, "owner_key", "order_400", 77);
        assertThat(created.getSuccess()).isTrue();

        UsedPaymentLockDto otherRelease = usedPaymentLockService.releaseLock(created.getLockKey(), 88);
        assertThat(otherRelease.getSuccess()).isFalse();
        assertThat(otherRelease.getMessage()).contains("권한");
        assertThat(inMemoryRedis).containsKey(created.getLockKey());

        UsedPaymentLockDto ownerRelease = usedPaymentLockService.releaseLock(created.getLockKey(), 77);
        assertThat(ownerRelease.getSuccess()).isTrue();
        assertThat(inMemoryRedis).doesNotContainKey(created.getLockKey());
    }
}
