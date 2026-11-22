"use strict";

import { filterFactory } from "../../util/filterFactory.js";
import { EmployeeRepository } from "../../repositories/personnel/employee/EmployeeRepository.js";
import { createMasterPage } from "../../core/page/createMasterPage.js";

export function createEmployeePage(config){
    // 社員・アルバイトそれぞれの選択状態を保持
    let originalWorkCategoryIds = [];
    return createMasterPage({
        ...config,
        idKey: "employeeId",
        repository: EmployeeRepository,
        buildDetailParams:
        (id) => ({
            state: APP.cache.common.state.INITIAL,
            employeeId: id
        }),
        model: config.model ?? {
            filters: { officeId: filterFactory.equals("officeId")}
        },
        // 開いているフォームの業務区分を初期化
        onOpen: async (data, formController) => {
            const form = document.getElementById(formController.formId);
            await loadWorkCategories(data.employeeId, form);
            originalWorkCategoryIds = getSelectedWorkCategoryIds(form);
            if(config.onOpen) await config.onOpen(data, formController);
        },
        beforeSave: (payload) => {
            const isInsert = !payload.employeeId || Number(payload.employeeId) === 0;
            if(isInsert){
                payload.category = config.category;
                if(payload.code == null || payload.code === ""){
                    payload.code = 0;
                }
                if((payload.companyId == null || Number(payload.companyId) === 0) && config.companyId != null && Number(config.companyId) !== 0){
                    payload.companyId = config.companyId;
                }
            }
            if(config.beforeSave){
                config.beforeSave(payload);
            }
        },
        // 対象フォームの業務区分を保存
        buildAdditionalPayload: () => ({
            workCategoryIds: getSelectedWorkCategoryIds(document.getElementById(config.formId))
        }),
        // 対象フォームの変更だけを検知
        hasAdditionalChanges: () => {
            const form = document.getElementById(config.formId);
            const currentIds = getSelectedWorkCategoryIds(form);
            return JSON.stringify(currentIds) !== JSON.stringify(originalWorkCategoryIds);
        },
    });
}

async function loadWorkCategories(employeeId, form){
    // 指定フォーム内の業務区分だけを操作
    const area = form?.querySelector("#employee-work-category-area");
    if(!area){
        return;
    }

    area.replaceChildren();
    const [categoryResult, memberResult] =
        await Promise.all([
            EmployeeRepository.findWorkCategories({state:APP.cache.common.state.INITIAL}),
            employeeId ? EmployeeRepository.findWorkCategoryMembers({employeeId, state:APP.cache.common.state.INITIAL}): Promise.resolve({data: []})
        ]);
    const categories = categoryResult.data ?? [];
    const members = memberResult.data ?? [];
    const selectedIds = new Set(members.filter(row => Number(row.state) === APP.cache.common.state.INITIAL).map(row => Number(row.employeeWorkCategoryId)));
    categories.forEach(category => {
        const label = document.createElement("label");
        const input = document.createElement("input");
        input.type = "checkbox";
        input.name = "employee-work-category";
        input.dataset.submit = "none";
        input.value = String(category.employeeWorkCategoryId);
        input.checked = selectedIds.has(Number(category.employeeWorkCategoryId));
        const text = document.createElement("span");
        text.textContent = category.name;
        label.append(input, text);
        area.append(label);
    });
}

// 指定フォームから選択済みの業務区分を取得
function getSelectedWorkCategoryIds(form){
    return [
        ...(form?.querySelectorAll('#employee-work-category-area input[name="employee-work-category"]:checked') ?? [])
    ].map(input => Number(input.value)).sort((a, b) => a - b);
}