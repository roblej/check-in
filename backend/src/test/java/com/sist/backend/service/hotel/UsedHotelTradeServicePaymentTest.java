package com.sist.backend.service.hotel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sist.backend.dto.UsedPaymentLockDto;
import com.sist.backend.entity.Customer;
import com.sist.backend.entity.RoomReservation;
import com.sist.backend.entity.UsedItem;
import com.sist.backend.entity.UsedPay;
import com.sist.backend.entity.UsedTrade;
import com.sist.backend.repository.CustomerRepository;
import com.sist.backend.repository.RoomReservationRepository;
import com.sist.backend.repository.UsedItemRepository;
import com.sist.backend.repository.UsedPayRepository;
import com.sist.backend.repository.UsedTradeRepository;
import com.sist.backend.service.UsedPaymentLockService;

@ExtendWith(MockitoExtension.class)
class UsedHotelTradeServicePaymentTest {

    @Mock
    private UsedTradeRepository usedTradeRepository;

    @Mock
    private UsedItemRepository usedItemRepository;

    @Mock
    private UsedPayRepository usedPayRepository;

    @Mock
    private RoomReservationRepository roomReservationRepository;

    @Mock
    private CustomerRepository customerRepository;

    @Mock
    private UsedPaymentLockService paymentLockService;

    @InjectMocks
    private UsedHotelTradeService usedHotelTradeService;

    private Map<String, Object> samplePaymentData(String paymentKey) {
        Map<String, Object> data = new HashMap<>();
        data.put("paymentKey", paymentKey);
        data.put("orderId", "used_order_100");
        data.put("totalAmount", 150000);
        data.put("cashAmount", 0);
        data.put("pointAmount", 10000);
        data.put("cardAmount", 140000);
        data.put("paymentMethod", "CARD");
        data.put("receiptUrl", "https://receipt.example/100");
        data.put("qrUrl", "https://qr.example/100");
        return data;
    }

    @Test
    @DisplayName("정상 결제 시 Redis 락 + DB 비관적 락 후 거래 확정·예약 소유권 이전·판매자 캐시 적립·락 해제가 수행된다")
    void createPayment_success_commitsAndReleasesLock() {
        Integer tradeIdx = 10;
        String paymentKey = "toss_pay_key_10";
        String lockKey = "lock:payment:key:" + paymentKey;

        UsedTrade trade = new UsedTrade();
        trade.setUsedTradeIdx(tradeIdx);
        trade.setUserItemIdx(20);
        trade.setSellerIdx(1);
        trade.setBuyerIdx(2);
        trade.setStstus(0);

        UsedItem item = new UsedItem();
        item.setUsedItemIdx(20);
        item.setReservIdx(30);
        item.setStatus(1);

        RoomReservation reservation = new RoomReservation();
        reservation.setReservIdx(30);
        reservation.setCustomerIdx(1);

        Customer seller = new Customer();
        seller.setCustomerIdx(1);
        seller.setCash(50000);

        when(paymentLockService.createLock(eq(tradeIdx), eq(paymentKey), eq("used_order_100"), isNull()))
                .thenReturn(UsedPaymentLockDto.builder().success(true).lockKey(lockKey).build());
        when(usedTradeRepository.findByIdForUpdate(tradeIdx)).thenReturn(Optional.of(trade));
        when(usedPayRepository.findByPaymentKey(paymentKey)).thenReturn(Optional.empty());
        when(usedPayRepository.save(any(UsedPay.class))).thenAnswer(inv -> {
            UsedPay p = inv.getArgument(0);
            p.setUsedPayIdx(999);
            return p;
        });
        when(usedItemRepository.findById(20)).thenReturn(Optional.of(item));
        when(roomReservationRepository.findById(30)).thenReturn(Optional.of(reservation));
        when(customerRepository.findById(1)).thenReturn(Optional.of(seller));
        when(paymentLockService.releaseLock(eq(lockKey), isNull()))
                .thenReturn(UsedPaymentLockDto.builder().success(true).build());

        UsedPay saved = usedHotelTradeService.createPayment(tradeIdx, samplePaymentData(paymentKey));

        assertThat(saved.getUsedPayIdx()).isEqualTo(999);
        assertThat(trade.getStstus()).isEqualTo(1);
        assertThat(item.getStatus()).isEqualTo(2);
        assertThat(reservation.getCustomerIdx()).isEqualTo(2);
        assertThat(seller.getCash()).isEqualTo(200000);

        verify(usedTradeRepository).findByIdForUpdate(tradeIdx);
        verify(paymentLockService).releaseLock(eq(lockKey), isNull());
    }

    @Test
    @DisplayName("Redis 락 획득에 실패하면 DB 비관적 락 조회 없이 즉시 예외를 발생시킨다")
    void createPayment_lockAcquisitionFails_stopsBeforeDbLock() {
        Integer tradeIdx = 11;
        String paymentKey = "toss_pay_key_11";

        when(paymentLockService.createLock(eq(tradeIdx), eq(paymentKey), eq("used_order_100"), isNull()))
                .thenReturn(UsedPaymentLockDto.builder().success(false).message("다른 요청이 이미 결제를 처리 중입니다.").build());

        assertThatThrownBy(() -> usedHotelTradeService.createPayment(tradeIdx, samplePaymentData(paymentKey)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("이미 결제를 처리 중");

        verify(usedTradeRepository, never()).findByIdForUpdate(any());
        verify(paymentLockService, never()).releaseLock(any(), any());
    }

    @Test
    @DisplayName("락 획득 후 DB 이중 체크에서 중복 paymentKey가 발견되면 예외를 던지고 반드시 락을 해제한다")
    void createPayment_duplicatePaymentDetectedAfterLock_releasesLockInFinally() {
        Integer tradeIdx = 12;
        String paymentKey = "toss_pay_key_dup";
        String lockKey = "lock:payment:key:" + paymentKey;

        UsedTrade trade = new UsedTrade();
        trade.setUsedTradeIdx(tradeIdx);
        trade.setStstus(0);

        UsedPay existingPay = new UsedPay();
        existingPay.setUsedPayIdx(500);

        when(paymentLockService.createLock(eq(tradeIdx), eq(paymentKey), eq("used_order_100"), isNull()))
                .thenReturn(UsedPaymentLockDto.builder().success(true).lockKey(lockKey).build());
        when(usedTradeRepository.findByIdForUpdate(tradeIdx)).thenReturn(Optional.of(trade));
        when(usedPayRepository.findByPaymentKey(paymentKey)).thenReturn(Optional.of(existingPay));
        when(paymentLockService.releaseLock(eq(lockKey), isNull()))
                .thenReturn(UsedPaymentLockDto.builder().success(true).build());

        assertThatThrownBy(() -> usedHotelTradeService.createPayment(tradeIdx, samplePaymentData(paymentKey)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("이미 처리된 결제");

        verify(usedPayRepository, never()).save(any());
        verify(paymentLockService).releaseLock(eq(lockKey), isNull());
    }

    @Test
    @DisplayName("비관적 락 조회 시 이미 완료된 거래(status=1)라면 결제를 거부하고 락을 해제한다")
    void createPayment_alreadyCompletedTradeAfterLock_releasesLockInFinally() {
        Integer tradeIdx = 13;
        String paymentKey = "toss_pay_key_13";
        String lockKey = "lock:payment:key:" + paymentKey;

        UsedTrade completedTrade = new UsedTrade();
        completedTrade.setUsedTradeIdx(tradeIdx);
        completedTrade.setStstus(1);

        UsedPay completedPay = new UsedPay();
        completedPay.setUsedPayIdx(700);
        completedPay.setStatus(1);

        when(paymentLockService.createLock(eq(tradeIdx), eq(paymentKey), eq("used_order_100"), isNull()))
                .thenReturn(UsedPaymentLockDto.builder().success(true).lockKey(lockKey).build());
        when(usedTradeRepository.findByIdForUpdate(tradeIdx)).thenReturn(Optional.of(completedTrade));
        when(usedPayRepository.findByPaymentKey(paymentKey)).thenReturn(Optional.empty());
        when(usedPayRepository.findByUsedTradeIdxOrderByCreatedAtDesc(tradeIdx)).thenReturn(List.of(completedPay));
        when(paymentLockService.releaseLock(eq(lockKey), isNull()))
                .thenReturn(UsedPaymentLockDto.builder().success(true).build());

        assertThatThrownBy(() -> usedHotelTradeService.createPayment(tradeIdx, samplePaymentData(paymentKey)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("이미 처리된 거래");

        verify(usedPayRepository, never()).save(any());
        verify(paymentLockService).releaseLock(eq(lockKey), isNull());
    }
}
