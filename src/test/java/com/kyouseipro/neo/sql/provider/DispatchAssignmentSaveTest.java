package com.kyouseipro.neo.sql.provider;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import com.kyouseipro.neo.domain.business.recycle.application.RecycleService;
import com.kyouseipro.neo.domain.operations.dispatch.query.DispatchAssignmentSqlProvider;
import com.kyouseipro.neo.security.OfficeAccessService;
import com.kyouseipro.neo.security.OrderAccessService;
import com.kyouseipro.neo.security.QueryAuthorizationService;
import com.kyouseipro.neo.sql.controller.QueryController;
import com.kyouseipro.neo.sql.model.SelectRequest;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;
import com.kyouseipro.neo.sql.service.SqlColumnValidator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class DispatchAssignmentSaveTest {

    private QueryController controller(BaseSqlRepository base) {
        SqlColumnValidator columnValidator = mock(SqlColumnValidator.class);

        QueryAuthorizationService authorizationService = mock(QueryAuthorizationService.class);
        when(authorizationService.isAllowed(any(), any(), any())).thenReturn(true);

        return new QueryController(new SqlProvider(List.of(new DispatchAssignmentSqlProvider())),
                null, null, base, null, new QueryBuilderProvider(List.of()), new QueryHandlerProvider(List.of()),
                columnValidator, mock(OfficeAccessService.class), authorizationService, mock(OrderAccessService.class), mock(RecycleService.class));
    }

    @Test
    void itemCsvFiltersByTheSelectedItemIds() {
        var definition = com.kyouseipro.neo.sql.query.business.order.OrderItemQuery.orderItemCsv();
        assertTrue(definition.getSql().contains("o.order_item_id IN (:ids)"));
        assertFalse(definition.getSql().contains("o.order_id IN (:ids)"));
    }

    @BeforeEach
    void setUpAuthentication() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "test@example.com",
                        null,
                        List.of()));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    // 廃止済みの共通更新APIから配車情報を変更できないことを確認する
    @Test
    void legacyDispatchWriteQueriesAreRejected() {
        var base = mock(BaseSqlRepository.class);

        for (String queryId : List.of(
            "dispatchAssignmentSave", "dispatchAssignmentDeleteByIds",
            "dailyCrewSave", "dailyCrewDeleteByIds",
            "dailyCrewMemberDeleteByIds")) {
            var req = new SelectRequest();
            req.setQueryId(queryId);
            req.setParams(Map.of("ids", List.of(12)));

            assertThrows(IllegalArgumentException.class, () -> controller(base).request(req));
        }

        verifyNoInteractions(base);
    }
}
