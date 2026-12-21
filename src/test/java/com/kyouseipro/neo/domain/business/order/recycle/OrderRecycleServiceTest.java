package com.kyouseipro.neo.domain.business.order.recycle;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import java.util.*;

import org.junit.jupiter.api.Test;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.business.recycle.application.RecycleService;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;
import com.kyouseipro.neo.sql.repository.SqlRepository;

class OrderRecycleServiceTest {

    private final SqlRepository sql = mock(SqlRepository.class);
    private final BaseSqlRepository base = mock(BaseSqlRepository.class);
    private final RecycleService recycle = mock(RecycleService.class);

    private final OrderRecycleService service =
        new OrderRecycleService(sql, base, recycle);

    private static final long ORDER_ID = 1023L;
    private static final int RECYCLE_ID = 10;
    private static final String EDITOR = "employee";

    // 受注情報を設定する
    private void mockOrder(String status, int companyId, int officeId) {
        when(sql.selectMap(
            contains("FROM dbo.orders"), eq(List.of(ORDER_ID))
        )).thenReturn(List.of(Map.of(
            "orderStatus", status,
            "primeConstractorId", companyId,
            "primeConstractorOfficeId", officeId
        )));
    }

    // 登録済みリサイクル明細を作成する
    private Map<String, Object> existingRow() {
        return new HashMap<>(Map.of(
            "recycleId", RECYCLE_ID,
            "recycleNumber", "7894561230789",
            "makerId", 1,
            "itemId", 2,
            "companyId", 1041,
            "officeId", 0,
            "recyclingFee", 1100,
            "paymentType", "CASH",
            "version", 1
        ));
    }

    private void mockExisting(Map<String, Object> row) {
        when(sql.selectMap(
            contains("CONVERT(char(10), use_date, 23)"),
            eq(List.of(ORDER_ID))
        )).thenReturn(List.of(row));
    }

    // 荷主変更時は未使用のリサイクル券にも反映する
    @Test
    void synchronizeCompanyAndOffice() {
        mockOrder("ACTIVE", 1042, 15);
        mockExisting(existingRow());

        service.saveAfterOrderUpdate(ORDER_ID, null, EDITOR);

        verify(base).update(
            eq(Tables.RECYCLE_BY_IDS),
            eq(Map.of(
                "recycleId", RECYCLE_ID,
                "version", 1,
                "companyId", 1042,
                "officeId", 15
            )),
            eq(EDITOR)
        );

        verifyNoInteractions(recycle);
    }

    // 荷主・支店に変更がなければ更新しない
    @Test
    void unchangedCompanyDoesNotUpdate() {
        mockOrder("ACTIVE", 1041, 0);
        mockExisting(existingRow());

        service.saveAfterOrderUpdate(ORDER_ID, null, EDITOR);

        verifyNoInteractions(base, recycle);
    }

    // 使用済みリサイクル券の荷主は変更できない
    @Test
    void usedRecycleCannotChangeCompany() {
        mockOrder("ACTIVE", 1042, 0);

        var old = existingRow();
        old.put("useDate", "2026-12-20");
        mockExisting(old);

        assertThrows(BusinessException.class, () ->
            service.saveAfterOrderUpdate(ORDER_ID, null, EDITOR)
        );

        verifyNoInteractions(base);
    }

    // 使用済みリサイクル券は削除できない
    @Test
    void usedRecycleCannotBeDeleted() {
        mockOrder("ACTIVE", 1041, 0);

        var old = existingRow();
        old.put("useDate", "2026-12-20");
        mockExisting(old);

        assertThrows(BusinessException.class, () ->
            service.saveAfterOrderUpdate(ORDER_ID, List.of(), EDITOR)
        );

        verifyNoInteractions(base);
    }

    // 使用済みリサイクル券の支払区分は変更できない
    @Test
    void usedRecycleCannotChangePaymentType() {
        mockOrder("ACTIVE", 1041, 0);

        var old = existingRow();
        old.put("useDate", "2026-12-20");
        mockExisting(old);

        var request = new HashMap<>(old);
        request.put("paymentType", "PREPAID");

        assertThrows(BusinessException.class, () ->
            service.saveAfterOrderUpdate(
                ORDER_ID, List.of(request), EDITOR
            )
        );

        verifyNoInteractions(base);
    }

    // 登録済み料金はマスターから再取得しない
    @Test
    void existingPriceIsPreserved() {
        mockOrder("ACTIVE", 1041, 0);

        var old = existingRow();
        mockExisting(old);

        var request = new HashMap<>(old);
        request.put("paymentType", "PREPAID");

        service.saveAfterOrderUpdate(
            ORDER_ID, List.of(request), EDITOR
        );

        verify(base).update(
            eq(Tables.RECYCLE_BY_IDS),
            argThat(p ->
                Objects.equals(p.get("recyclingFee"), 1100)
                && Objects.equals(p.get("paymentType"), "PREPAID")
                && Objects.equals(p.get("version"), 1)
            ),
            eq(EDITOR)
        );

        verifyNoInteractions(recycle);
    }

    // 通常の受注保存から使用日は登録できない
    @Test
    void useDateCannotBeSetFromOrderEdit() {
        mockOrder("ACTIVE", 1041, 0);

        var old = existingRow();
        mockExisting(old);

        var request = new HashMap<>(old);
        request.put("useDate", "2026-12-20");

        assertThrows(BusinessException.class, () ->
            service.saveAfterOrderUpdate(
                ORDER_ID, List.of(request), EDITOR
            )
        );

        verifyNoInteractions(base);
    }

    // 精算待ちの受注ではリサイクル明細を変更できない
    @Test
    void awaitingSettlementCannotChangeRecycles() {
        mockOrder("AWAITING_SETTLEMENT", 1041, 0);

        assertThrows(BusinessException.class, () ->
            service.saveAfterOrderUpdate(
                ORDER_ID, List.of(existingRow()), EDITOR
            )
        );

        verifyNoInteractions(base, recycle);
    }
}