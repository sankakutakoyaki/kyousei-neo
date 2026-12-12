package com.kyouseipro.neo.domain.management.timeworks.repository;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Repository;

import com.kyouseipro.neo.common.enums.code.EmployeeCategory;
import com.kyouseipro.neo.common.enums.code.CompanyCategory;
import com.kyouseipro.neo.common.enums.code.State;
import com.kyouseipro.neo.domain.management.timeworks.model.OriginalTimework;
import com.kyouseipro.neo.domain.management.timeworks.model.TimeworkListItem;
import com.kyouseipro.neo.domain.management.timeworks.model.TimeworkMonthlyItem;
import com.kyouseipro.neo.domain.management.timeworks.model.TimeworkStatus;
import com.kyouseipro.neo.common.combo.entity.ComboDto;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Repository
@RequiredArgsConstructor
public class TimeworkRepository {
    private final SqlRepository sqlRepository;

    public TimeworkStatus findTodayByIdentifier(String identifier, LocalDate workDate) {
        return sqlRepository.queryOneOrNull("""
            SELECT TOP (1) e.employee_id, e.full_name, e.office_id,
                   COALESCE(o.name, '') AS office_name,
                   t.timework_id,
                   COALESCE(te.edit_start_time, t.start_time) AS start_time,
                   COALESCE(te.edit_end_time, t.end_time) AS end_time
            FROM employees e
            LEFT JOIN offices o ON o.office_id = e.office_id AND o.state = ?
            LEFT JOIN timeworks t ON t.employee_id = e.employee_id
                 AND t.state = ?
                 AND (
                     CAST(t.start_time AS DATE) = ?
                     OR (t.end_time IS NULL AND t.start_time >= DATEADD(HOUR, -24, SYSDATETIME()))
                 )
            OUTER APPLY (
                SELECT TOP (1) edit_start_time, edit_end_time
                FROM timework_edits
                WHERE timework_id = t.timework_id AND state = ?
                ORDER BY timework_edit_id DESC
            ) te
            WHERE e.state = ?
              AND (CONVERT(NVARCHAR(30), e.employee_id) = ? OR CONVERT(NVARCHAR(100), e.code) = ?)
            ORDER BY
                CASE WHEN CONVERT(NVARCHAR(30), e.employee_id) = ? THEN 0 ELSE 1 END,
                CASE WHEN t.start_time IS NOT NULL AND t.end_time IS NULL THEN 0 ELSE 1 END,
                t.start_time DESC
            """, (ps, ignored) -> {
                ps.setInt(1, State.INITIAL.getCode());
                ps.setInt(2, State.INITIAL.getCode());
                ps.setObject(3, workDate);
                ps.setInt(4, State.INITIAL.getCode());
                ps.setInt(5, State.INITIAL.getCode());
                ps.setString(6, identifier);
                ps.setString(7, identifier);
                ps.setString(8, identifier);
            }, rs -> {
                Number idValue = (Number) rs.getObject("timework_id");
                Number officeValue = (Number) rs.getObject("office_id");
                LocalDateTime startTime = toLocalDateTime(rs.getTimestamp("start_time"));
                LocalDateTime endTime = toLocalDateTime(rs.getTimestamp("end_time"));
                return new TimeworkStatus(
                    idValue == null ? null : idValue.longValue(),
                    rs.getLong("employee_id"),
                    rs.getString("full_name"),
                    officeValue == null ? null : officeValue.longValue(),
                    rs.getString("office_name"),
                    workDate,
                    startTime,
                    endTime,
                    endTime != null ? "FINISHED" : startTime != null ? "WORKING" : "NOT_STARTED",
                    endTime != null ? "退勤済み" : startTime != null ? "勤務中" : "未出勤",
                    startTime == null,
                    startTime != null && endTime == null
                );
            }, null);
    }

    public TimeworkStatus findTodayByEmployeeId(long employeeId, LocalDate workDate) {
        return findTodayByIdentifier(Long.toString(employeeId), workDate);
    }

    public TimeworkStatus findTodayByAccount(String account, LocalDate workDate) {
        return sqlRepository.queryOneOrNull("""
            SELECT TOP (1) e.employee_id, e.full_name, e.office_id,
                   COALESCE(o.name, '') AS office_name,
                   t.timework_id,
                   COALESCE(te.edit_start_time, t.start_time) AS start_time,
                   COALESCE(te.edit_end_time, t.end_time) AS end_time
            FROM employees e
            LEFT JOIN offices o ON o.office_id = e.office_id AND o.state = ?
            LEFT JOIN timeworks t ON t.employee_id = e.employee_id
                 AND t.state = ?
                 AND (
                     CAST(t.start_time AS DATE) = ?
                     OR (t.end_time IS NULL AND t.start_time >= DATEADD(HOUR, -24, SYSDATETIME()))
                 )
            OUTER APPLY (
                SELECT TOP (1) edit_start_time, edit_end_time
                FROM timework_edits
                WHERE timework_id = t.timework_id AND state = ?
                ORDER BY timework_edit_id DESC
            ) te
            WHERE e.state = ? AND e.account = ?
            ORDER BY
                CASE WHEN t.start_time IS NOT NULL AND t.end_time IS NULL THEN 0 ELSE 1 END,
                t.start_time DESC
            """, (ps, ignored) -> {
                ps.setInt(1, State.INITIAL.getCode());
                ps.setInt(2, State.INITIAL.getCode());
                ps.setObject(3, workDate);
                ps.setInt(4, State.INITIAL.getCode());
                ps.setInt(5, State.INITIAL.getCode());
                ps.setString(6, account);
            }, rs -> toStatus(rs, workDate), null);
    }

    public List<TimeworkListItem> findList(LocalDate workDate, Long officeId, Long employeeId) {
        StringBuilder sql = new StringBuilder("""
            SELECT t.timework_id, t.employee_id, e.full_name, e.office_id,
                   COALESCE(o.name, '') AS office_name,
                   CAST(t.start_time AS DATE) AS work_date,
                   COALESCE(te.edit_start_time, t.start_time) AS start_time,
                   COALESCE(te.edit_end_time, t.end_time) AS end_time,
                   t.version
            FROM timeworks t
            INNER JOIN employees e ON e.employee_id = t.employee_id AND e.state = ?
            LEFT JOIN offices o ON o.office_id = e.office_id AND o.state = ?
            OUTER APPLY (
                SELECT TOP (1) edit_start_time, edit_end_time
                FROM timework_edits
                WHERE timework_id = t.timework_id AND state = ?
                ORDER BY timework_edit_id DESC
            ) te
            WHERE t.state = ?
              AND t.start_time >= ?
              AND t.start_time < ?
            """);
        if (officeId != null) sql.append(" AND e.office_id = ?");
        if (employeeId != null) sql.append(" AND t.employee_id = ?");
        sql.append(" ORDER BY t.start_time, e.full_name");

        return sqlRepository.queryList(sql.toString(), (ps, ignored) -> {
            int index = 1;
            ps.setInt(index++, State.INITIAL.getCode());
            ps.setInt(index++, State.INITIAL.getCode());
            ps.setInt(index++, State.INITIAL.getCode());
            ps.setInt(index++, State.INITIAL.getCode());
            ps.setTimestamp(index++, Timestamp.valueOf(workDate.atStartOfDay()));
            ps.setTimestamp(index++, Timestamp.valueOf(workDate.plusDays(1).atStartOfDay()));
            if (officeId != null) ps.setLong(index++, officeId);
            if (employeeId != null) ps.setLong(index, employeeId);
        }, rs -> {
            Number officeValue = (Number) rs.getObject("office_id");
            return new TimeworkListItem(
                rs.getLong("timework_id"), rs.getLong("employee_id"), rs.getString("full_name"),
                officeValue == null ? null : officeValue.longValue(), rs.getString("office_name"),
                rs.getObject("work_date", LocalDate.class),
                toLocalDateTime(rs.getTimestamp("start_time")),
                toLocalDateTime(rs.getTimestamp("end_time")), rs.getInt("version"),
                null,
                toLocalDateTime(rs.getTimestamp("start_time")),
                toLocalDateTime(rs.getTimestamp("end_time")),
                null, null
            );
        }, null);
    }

    /**
     * 月別勤怠：指定社員の締め期間を全日付取得する。
     * 勤怠やシフトが未登録の日も1日1行で返す。
     */
    public List<TimeworkMonthlyItem> findMonthlyList(long employeeId, LocalDate from, LocalDate to) {
        return sqlRepository.queryList("""
            WITH dates AS (
                SELECT CAST(? AS date) AS work_date
                UNION ALL
                SELECT DATEADD(DAY, 1, work_date)
                FROM dates
                WHERE work_date < ?
            )
            SELECT
                d.work_date,
                e.employee_id,
                t.timework_id,
                t.version,
                te.timework_edit_id,
                s.shift_type,
                s.office_id AS shift_office_id,
                t.start_time AS original_start_time,
                t.end_time AS original_end_time,
                te.edit_start_time,
                te.edit_end_time
            FROM dates d
            INNER JOIN employees e
                ON e.employee_id = ? AND e.state = ?
            OUTER APPLY (
                SELECT TOP (1) es.shift_type, es.office_id
                FROM employee_shifts es
                WHERE es.employee_id = e.employee_id
                AND es.work_date = d.work_date
                AND es.state = ?
                ORDER BY es.employee_shift_id DESC
            ) s
            LEFT JOIN timeworks t
                ON t.employee_id = e.employee_id
                AND t.work_date = d.work_date
                AND t.state = ?
            OUTER APPLY (
                SELECT TOP (1)
                    te.timework_edit_id,
                    te.edit_start_time,
                    te.edit_end_time
                FROM timework_edits te
                WHERE te.timework_id = t.timework_id
                AND te.state = ?
                ORDER BY te.timework_edit_id DESC
            ) te
            ORDER BY d.work_date
            OPTION (MAXRECURSION 100)
            """, (ps, ignored) -> {
                ps.setObject(1, from);
                ps.setObject(2, to);
                ps.setLong(3, employeeId);
                ps.setInt(4, State.INITIAL.getCode());
                ps.setInt(5, State.INITIAL.getCode());
                ps.setInt(6, State.INITIAL.getCode());
                ps.setInt(7, State.INITIAL.getCode());
            }, rs -> new TimeworkMonthlyItem(
                rs.getObject("work_date", LocalDate.class),
                rs.getLong("employee_id"),
                nullableLong(rs.getObject("timework_id")),
                rs.getObject("version") == null ? null : rs.getInt("version"),
                nullableLong(rs.getObject("timework_edit_id")),
                rs.getObject("shift_type") == null ? null : rs.getInt("shift_type"),
                nullableLong(rs.getObject("shift_office_id")),
                toLocalDateTime(rs.getTimestamp("original_start_time")),
                toLocalDateTime(rs.getTimestamp("original_end_time")),
                toLocalDateTime(rs.getTimestamp("edit_start_time")),
                toLocalDateTime(rs.getTimestamp("edit_end_time"))
            ), null);
    }

    public List<TimeworkListItem> findManagementList(LocalDate from, LocalDate to, Long officeId, Long employeeId) {
        StringBuilder sql = new StringBuilder("""
            SELECT t.timework_id, t.employee_id, e.full_name, e.office_id,
                   COALESCE(o.name, '') AS office_name,
                   t.work_date,
                   COALESCE(te.edit_start_time, t.start_time) AS start_time,
                   COALESCE(te.edit_end_time, t.end_time) AS end_time,
                   t.start_time AS original_start_time,
                   t.end_time AS original_end_time,
                   te.timework_edit_id, te.edit_start_time, te.edit_end_time,
                   t.version
            FROM timeworks t
            INNER JOIN employees e ON e.employee_id = t.employee_id AND e.state = ?
            LEFT JOIN offices o ON o.office_id = e.office_id AND o.state = ?
            OUTER APPLY (
                SELECT TOP (1) timework_edit_id, edit_start_time, edit_end_time
                FROM timework_edits
                WHERE timework_id = t.timework_id AND state = ?
                ORDER BY timework_edit_id DESC
            ) te
            WHERE t.work_date BETWEEN ? AND ? AND t.state = ?
            """);
        if (officeId != null) sql.append(" AND e.office_id = ?");
        if (employeeId != null) sql.append(" AND e.employee_id = ?");
        sql.append(" ORDER BY t.work_date, e.office_id, e.full_name");
        return sqlRepository.queryList(sql.toString(), (ps, ignored) -> {
            ps.setInt(1, State.INITIAL.getCode());
            ps.setInt(2, State.INITIAL.getCode());
            ps.setInt(3, State.INITIAL.getCode());
            ps.setObject(4, from);
            ps.setObject(5, to);
            ps.setInt(6, State.INITIAL.getCode());
            int index = 7;
            if (officeId != null) ps.setLong(index++, officeId);
            if (employeeId != null) ps.setLong(index, employeeId);
        }, rs -> {
            Number officeValue = (Number) rs.getObject("office_id");
            return new TimeworkListItem(
                rs.getLong("timework_id"), rs.getLong("employee_id"), rs.getString("full_name"),
                officeValue == null ? null : officeValue.longValue(), rs.getString("office_name"),
                rs.getObject("work_date", LocalDate.class),
                toLocalDateTime(rs.getTimestamp("start_time")),
                toLocalDateTime(rs.getTimestamp("end_time")), rs.getInt("version"),
                nullableLong(rs.getObject("timework_edit_id")),
                toLocalDateTime(rs.getTimestamp("original_start_time")),
                toLocalDateTime(rs.getTimestamp("original_end_time")),
                toLocalDateTime(rs.getTimestamp("edit_start_time")),
                toLocalDateTime(rs.getTimestamp("edit_end_time"))
            );
        }, null);
    }

    public List<ComboDto> findEmployeeCombo(Long officeId) {
        StringBuilder sql = new StringBuilder("""
            SELECT employee_id, code, full_name, office_id
            FROM employees
            WHERE state = ?
              AND category IN (?, ?)
            """);
        if (officeId != null) sql.append(" AND office_id = ?");
        sql.append(" ORDER BY employee_id");
        return sqlRepository.queryList(sql.toString(), (ps, ignored) -> {
            ps.setInt(1, State.INITIAL.getCode());
            ps.setInt(2, EmployeeCategory.FULLTIME.getCode());
            ps.setInt(3, EmployeeCategory.PARTTIME.getCode());
            if (officeId != null) ps.setLong(4, officeId);
        }, rs -> {
            Number officeValue = (Number) rs.getObject("office_id");
            return new ComboDto(
                rs.getLong("employee_id"),
                rs.getString("code") + " " + rs.getString("full_name"),
                officeValue == null ? null : officeValue.longValue()
            );
        }, null);
    }

    public OriginalTimework findOriginal(long timeworkId) {
        return sqlRepository.queryOneOrNull("""
            SELECT start_time, end_time FROM timeworks
            WHERE timework_id = ? AND state = ?
            """, (ps, ignored) -> {
                ps.setLong(1, timeworkId);
                ps.setInt(2, State.INITIAL.getCode());
            }, rs -> new OriginalTimework(
                toLocalDateTime(rs.getTimestamp("start_time")),
                toLocalDateTime(rs.getTimestamp("end_time"))
            ), null);
    }

    public Long saveEdit(long timeworkId, LocalDateTime editStartTime, LocalDateTime editEndTime, String editor) {
        return sqlRepository.queryOne("""
            SET XACT_ABORT ON;
            BEGIN TRY
                BEGIN TRANSACTION;

                DECLARE @locked_edit_id BIGINT;
                SELECT @locked_edit_id = timework_edit_id
                FROM timework_edits WITH (UPDLOCK, HOLDLOCK)
                WHERE timework_id = ? AND state = ?;

                UPDATE timework_edits
                SET state = ?, update_date = SYSDATETIME(), update_user = ?, version = version + 1
                WHERE timework_id = ? AND state = ?;

                IF (? IS NOT NULL OR ? IS NOT NULL)
                BEGIN
                    INSERT INTO timework_edits(
                        timework_id, edit_start_time, edit_end_time, regist_user, update_user
                    ) VALUES (?, ?, ?, ?, ?);
                END;

                COMMIT TRANSACTION;

                SELECT (
                    SELECT TOP (1) timework_edit_id
                    FROM timework_edits
                    WHERE timework_id = ? AND state = ?
                    ORDER BY timework_edit_id DESC
                ) AS timework_edit_id;
            END TRY
            BEGIN CATCH
                IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
                THROW;
            END CATCH;
            """, (ps, ignored) -> {
                int index = 1;
                ps.setLong(index++, timeworkId);
                ps.setInt(index++, State.INITIAL.getCode());
                ps.setInt(index++, State.UPDATE.getCode());
                ps.setString(index++, editor);
                ps.setLong(index++, timeworkId);
                ps.setInt(index++, State.INITIAL.getCode());
                setTimestamp(ps, index++, editStartTime);
                setTimestamp(ps, index++, editEndTime);
                ps.setLong(index++, timeworkId);
                setTimestamp(ps, index++, editStartTime);
                setTimestamp(ps, index++, editEndTime);
                ps.setString(index++, editor);
                ps.setString(index++, editor);
                ps.setLong(index++, timeworkId);
                ps.setInt(index++, State.INITIAL.getCode());
            }, rs -> nullableLong(rs.getObject("timework_edit_id")), null);
    }

    public long insertStart(long employeeId, LocalDate workDate, LocalDateTime stampedAt, String editor) {
        return sqlRepository.insert("""
            INSERT INTO timeworks(employee_id, start_time, regist_user, update_user)
            OUTPUT INSERTED.timework_id
            VALUES (?, ?, ?, ?)
            """, (ps, ignored) -> {
                ps.setLong(1, employeeId);
                ps.setTimestamp(2, Timestamp.valueOf(stampedAt));
                ps.setString(3, editor);
                ps.setString(4, editor);
            }, rs -> rs.getLong(1), null);
    }

    public int updateEnd(long timeworkId, LocalDateTime stampedAt, String editor) {
        return sqlRepository.updateRequired("""
            UPDATE timeworks
            SET end_time = ?, update_date = SYSDATETIME(), update_user = ?, version = version + 1
            WHERE timework_id = ? AND state = ? AND start_time IS NOT NULL AND end_time IS NULL
            """, List.of(Timestamp.valueOf(stampedAt), editor, timeworkId, State.INITIAL.getCode()),
            "すでに退勤済みです。画面を再読み込みしてください。");
    }

    /**
     * 本人打刻時の位置情報を保存する。
     * 位置情報が取得できなかった場合は登録しない。
     */
    public void insertLocation(
        long timeworkId, String stampType,
        double latitude, double longitude, double accuracy,
        LocalDateTime recordedAt, String editor
    ) {
        sqlRepository.updateRequired("""
            INSERT INTO timework_locations (
                timework_id, stamp_type, latitude, longitude,
                accuracy, recorded_at, regist_user
            )
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """, List.of(
                timeworkId, stampType, latitude, longitude,
                accuracy, Timestamp.valueOf(recordedAt), editor
            ), "打刻位置情報を保存できませんでした。");
    }

    private static LocalDateTime toLocalDateTime(Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }

    private static Long nullableLong(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static void setTimestamp(java.sql.PreparedStatement ps, int index, LocalDateTime value)
        throws java.sql.SQLException {
        if (value == null) ps.setNull(index, java.sql.Types.TIMESTAMP);
        else ps.setTimestamp(index, Timestamp.valueOf(value));
    }

    private static TimeworkStatus toStatus(java.sql.ResultSet rs, LocalDate workDate) throws java.sql.SQLException {
        Number idValue = (Number) rs.getObject("timework_id");
        Number officeValue = (Number) rs.getObject("office_id");
        LocalDateTime startTime = toLocalDateTime(rs.getTimestamp("start_time"));
        LocalDateTime endTime = toLocalDateTime(rs.getTimestamp("end_time"));
        return new TimeworkStatus(
            idValue == null ? null : idValue.longValue(), rs.getLong("employee_id"),
            rs.getString("full_name"), officeValue == null ? null : officeValue.longValue(),
            rs.getString("office_name"), workDate, startTime, endTime,
            endTime != null ? "FINISHED" : startTime != null ? "WORKING" : "NOT_STARTED",
            endTime != null ? "退勤済み" : startTime != null ? "勤務中" : "未出勤",
            startTime == null, startTime != null && endTime == null
        );
    }

    /**
     * 打刻画面用：全営業所の当日出勤予定者と打刻情報を取得する。
     * 未打刻者も表示し、勤務先営業所は当日のシフトを優先する。
     */
    public List<TimeworkListItem> findTodayShiftList(LocalDate workDate) {
        String sql = """
            SELECT
                COALESCE(t.timework_id, 0) AS timework_id,
                e.employee_id,
                e.full_name,
                es.office_id,
                COALESCE(o.name, '') AS office_name,
                es.work_date,
                COALESCE(te.edit_start_time, t.start_time) AS start_time,
                COALESCE(te.edit_end_time, t.end_time) AS end_time,
                COALESCE(t.version, 0) AS version
            FROM employees e
            CROSS APPLY (
                SELECT TOP (1) s.office_id, s.work_date
                FROM employee_shifts s
                WHERE s.employee_id = e.employee_id
                AND s.work_date = ?
                AND s.shift_type = 1
                AND s.state = ?
                ORDER BY s.employee_shift_id DESC
            ) es
            LEFT JOIN offices o
                ON o.office_id = es.office_id
                AND o.state = ?
            LEFT JOIN timeworks t
                ON t.employee_id = e.employee_id
                AND t.work_date = es.work_date
                AND t.state = ?
            OUTER APPLY (
                SELECT TOP (1) edit_start_time, edit_end_time
                FROM timework_edits
                WHERE timework_id = t.timework_id
                AND state = ?
                ORDER BY timework_edit_id DESC
            ) te

            /* シフト画面と同じ並び順に必要な情報を取得 */
            LEFT JOIN companies c
                ON c.company_id = e.company_id
                AND c.state = ?
            LEFT JOIN employee_positions ep
                ON ep.employee_position_id = e.employee_position_id
                AND ep.state = ?
            OUTER APPLY (
                /* 業務区分の優先順位を社員ごとに1件へ集約 */
                SELECT MIN(CASE
                    WHEN m.employee_work_category_id = 1 THEN 1
                    WHEN m.employee_work_category_id = 2 THEN 2
                    WHEN m.employee_work_category_id = 3 THEN 3
                    ELSE 9
                END) AS work_order
                FROM employee_work_category_members m
                WHERE m.employee_id = e.employee_id
                    AND m.state = ?
            ) wc
            WHERE e.state = ?
            ORDER BY
                es.office_id,
                /* 社員 → アルバイト → 協力会社 */
                CASE
                    WHEN c.category = ? AND e.category = ? THEN 0
                    WHEN c.category = ? AND e.category = ? THEN 1
                    ELSE 2
                END,
                /* 部長～係長を先に表示 */
                CASE WHEN ep.display_order < 50 THEN 0 ELSE 1 END,
                /* 管理職は役職順 */
                CASE WHEN ep.display_order < 50
                    THEN ep.display_order ELSE 9999 END,
                /* 主任以下は配送 → 工事 → 事務 */
                CASE
                    WHEN ep.display_order >= 50
                        OR e.employee_position_id IS NULL
                    THEN COALESCE(wc.work_order, 9)
                    ELSE 0
                END,
                /* 同じ業務区分内では主任を優先 */
                COALESCE(ep.display_order, 9999),
                c.name,
                e.full_name,
                e.employee_id
            """;

        return sqlRepository.queryList(sql, (ps, ignored) -> {
            ps.setObject(1, workDate);
            // シフト・勤怠・会社・役職・業務区分の有効状態
            for (int i = 2; i <= 9; i++) {
                ps.setInt(i, State.INITIAL.getCode());
            }
            // シフト画面と同じ雇用区分の優先順位
            ps.setInt(10, CompanyCategory.OWN.getCode());
            ps.setInt(11, EmployeeCategory.FULLTIME.getCode());
            ps.setInt(12, CompanyCategory.OWN.getCode());
            ps.setInt(13, EmployeeCategory.PARTTIME.getCode());
        }, rs -> new TimeworkListItem(
            rs.getLong("timework_id"),
            rs.getLong("employee_id"),
            rs.getString("full_name"),
            rs.getLong("office_id"),
            rs.getString("office_name"),
            rs.getObject("work_date", LocalDate.class),
            toLocalDateTime(rs.getTimestamp("start_time")),
            toLocalDateTime(rs.getTimestamp("end_time")),
            rs.getInt("version"),
            null, null, null, null, null
        ), null);
    }
}
