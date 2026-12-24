package com.kyouseipro.neo.sql.query.operations.dispatch;

import java.util.List;

import com.kyouseipro.neo.sql.model.QueryDefinition;

public class DispatchAssignmentQuery {

    public static QueryDefinition dispatchAssignmentList() {
        return QueryDefinition.select(
            """
            SELECT
                da.dispatch_assignment_id,
                da.order_id,
                da.daily_crew_id,
                da.visit_order,
                da.remarks,
                da.version,
                da.state,

                o.request_number,
                o.visit_date,
                o.visit_time,
                o.title,
                o.postal_code,
                o.full_address,
                o.contact_information,
                o.own_office_id,
                o.order_status,
                o.state AS order_state,
                wr.result_type,
                wr.reason AS result_reason,CONVERT(char(19),wr.update_date,120) AS result_reported_at

            FROM dispatch_assignments da

            LEFT OUTER JOIN orders o
                ON o.order_id = da.order_id
                AND o.state IN (?, 2)

            LEFT JOIN daily_crews result_crew
                ON result_crew.daily_crew_id = da.daily_crew_id AND result_crew.state = 0
            LEFT JOIN dbo.order_work_results wr
                ON wr.dispatch_assignment_id = da.dispatch_assignment_id
                AND wr.work_date = result_crew.work_date AND wr.state = 0

            WHERE da.state = ?
                AND da.daily_crew_id = ?

            ORDER BY
                da.visit_order,
                da.dispatch_assignment_id
            """,
            List.of(
                "state",
                "state",
                "dailyCrewId"
            )
        );
    }

    public static QueryDefinition dispatchAssignmentNextVisitOrder() {
        return QueryDefinition.select(
            """
            SELECT
                COALESCE(
                    MAX(visit_order),
                    0
                ) + 1 AS next_visit_order
            FROM dispatch_assignments
            WHERE daily_crew_id = ?
            AND state = ?
            """,
            List.of(
                "dailyCrewId",
                "state"
            )
        );
    }

    public static QueryDefinition dispatchAssignmentResetList() {
        return QueryDefinition.select(
            """
            SELECT
                da.dispatch_assignment_id,
                da.order_id,
                da.version

            FROM dispatch_assignments da

            INNER JOIN daily_crews dc
                ON dc.daily_crew_id = da.daily_crew_id
            AND dc.state = ?

            WHERE dc.work_date = ?
            AND dc.office_id = ?
            AND dc.dispatch_category = ?
            AND da.state = ?

            ORDER BY
                da.dispatch_assignment_id
            """,
            List.of(
                "state",
                "workDate",
                "officeId",
                "dispatchCategory",
                "state"
            )
        );
    }

    public static QueryDefinition dispatchAssignmentListByOrderId() {
        return QueryDefinition.select(
            """
            SELECT
                da.dispatch_assignment_id,
                da.order_id,
                da.daily_crew_id,
                da.version,

                dc.work_date,
                dc.office_id,
                dc.dispatch_category,

                v.vehicle_name,
                v.registration_area,
                v.registration_class,
                v.registration_kana,
                v.registration_number

            FROM dispatch_assignments da

            INNER JOIN daily_crews dc
                ON dc.daily_crew_id = da.daily_crew_id
                AND dc.state = ?

            LEFT OUTER JOIN vehicles v
                ON v.vehicle_id = dc.vehicle_id
                AND v.state = ?

            WHERE da.state = ?
            AND da.order_id = ?

            ORDER BY
                dc.work_date,
                da.dispatch_assignment_id
            """,
            List.of(
                "state",
                "state",
                "state",
                "orderId"
            )
        );
    }
}
