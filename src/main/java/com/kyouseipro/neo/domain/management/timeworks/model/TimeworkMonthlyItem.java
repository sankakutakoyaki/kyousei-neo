package com.kyouseipro.neo.domain.management.timeworks.model;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 月別勤怠管理の1日分の表示データ。
 * 勤怠未登録の日も表現できるよう、勤怠IDと時刻はNULLを許容する。
 */
public record TimeworkMonthlyItem(
    LocalDate workDate,
    Long employeeId,
    Long timeworkId,
    Integer version,
    Long timeworkEditId,
    Integer shiftType,
    Long shiftOfficeId,
    LocalDateTime originalStartTime,
    LocalDateTime originalEndTime,
    LocalDateTime editStartTime,
    LocalDateTime editEndTime
) {}