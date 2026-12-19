"use strict";

import { api } from "../../core/api/apiService.js";
import { DialogService } from "../../core/ui/dialog/DialogService.js";
import { getToday } from "../../util/time.js";

const ENDPOINT = "/api/master/client-prices";

export async function initClientPricePage() {
    const root = document.getElementById("tab-03");
    if (!root) return;

    const company = root.querySelector("#client-price-company");
    const date = root.querySelector("#client-price-date");
    const body = root.querySelector("[data-client-price-body]");
    const status = root.querySelector("[data-client-price-status]");
    const searchButton = root.querySelector('[data-client-price-action="search"]');
    const saveButton = root.querySelector('[data-client-price-action="save"]');

    let loaded = null;
    let entries = [];
    let busy = false;

    date.value = getToday();

    // 現在の検索条件を取得する
    const conditions = () => ({
        clientCompanyId: company.value,
        effectiveFrom: date.value
    });

    const sameConditions = () =>
        loaded !== null
        && loaded.clientCompanyId === company.value
        && loaded.effectiveFrom === date.value;

    const hasChanges = () => entries.some(({input}) =>
        input.value !== "" || input.validity.badInput
    );

    function updateButtons() {
        company.disabled = busy;
        date.disabled = busy;
        searchButton.disabled = busy || !company.value || !date.value;
        saveButton.disabled = busy || !sameConditions() || !hasChanges();

        entries.forEach(({input}) => {
            input.disabled = busy || !sameConditions();
        });
    }

    // APIの一覧取得結果を配列にする
    async function getList(url) {
        const res = await api.get(url);
        const data = Array.isArray(res) ? res : res?.data;
        if (!Array.isArray(data)) {
            throw new Error("一覧を取得できませんでした。");
        }
        return data;
    }

    function appendCell(row, value, right = false) {
        const td = document.createElement("td");
        td.textContent = value ?? "-----";

        if (right) td.classList.add("text-right");

        row.appendChild(td);
        return td;
    }

    // 取得した作業マスターと単価を表示する
    function renderRows(rows) {
        body.replaceChildren();
        entries = [];

        for (const item of rows) {
            const tr = document.createElement("tr");

            appendCell(tr, item.workCode ?? "登録なし");
            appendCell(tr, item.workName);
            appendCell(tr,
                item.clientPrice == null
                    ? "未設定"
                    : Number(item.clientPrice).toLocaleString("ja-JP"),
                true
            );
            appendCell(tr, item.effectiveFrom);

            const td = appendCell(tr, "", true);
            const input = document.createElement("input");

            input.type = "number";
            input.min = "0";
            input.max = "2147483647";
            input.step = "1";
            input.className = "normal-input client-price-input text-right";
            input.setAttribute("aria-label", `${item.workName}の新単価`);

            td.appendChild(input);
            body.appendChild(tr);

            entries.push({item, input});
        }

        updateButtons();
    }

    async function loadPrices(params) {
        const query = new URLSearchParams(params);
        const rows = await getList(`${ENDPOINT}?${query}`);

        loaded = params;
        renderRows(rows);

        status.textContent = `${rows.length}件`;
    }

    // 荷主・適用開始日を指定して検索する
    async function search() {
        if (busy || !company.value || !date.value) return;

        if (hasChanges()
            && !(await DialogService.confirm("未保存の単価入力があります。検索し直しますか？"))) {
            return;
        }

        busy = true;
        updateButtons();

        try {
            await loadPrices(conditions());
        } catch (error) {
            DialogService.error(error.message || "検索に失敗しました。");
        } finally {
            busy = false;
            updateButtons();
        }
    }

    // 入力された行だけを一括保存する
    async function save() {
        if (busy || !sameConditions() || !hasChanges()) return;

        const rows = [];

        for (const {item, input} of entries) {
            if (!input.validity.valid) {
                DialogService.error("単価は0以上の整数で入力してください。");
                input.focus();
                return;
            }

            if (input.value === "") continue;

            // 同じ適用開始日の設定だけを更新対象にする
            const sameDate = item.effectiveFrom === loaded.effectiveFrom;

            rows.push({
                workMasterId: item.workMasterId,
                clientPrice: Number(input.value),
                expectedPriceId: sameDate
                    ? item.workMasterClientPriceId : null,
                expectedVersion: sameDate
                    ? item.version : null
            });
        }

        if (!rows.length) return;

        const params = {...loaded};

        if (!(await DialogService.confirm(`${rows.length}件の単価を保存しますか？`))) {
            return;
        }

        busy = true;
        updateButtons();

        try {
            const res = await api.post(ENDPOINT, {
                clientCompanyId: Number(params.clientCompanyId),
                effectiveFrom: params.effectiveFrom,
                rows
            });

            const count = res?.data ?? res;

            if (!Number.isInteger(count) || count < 0) {
                throw new Error("保存結果を確認できませんでした。");
            }

            // 保存済みの入力を再送しないようにする
            loaded = null;
            entries.forEach(({input}) => input.value = "");

            try {
                await loadPrices(params);
                status.textContent = `${count}件の単価を保存しました。`;
            } catch (error) {
                status.textContent = "保存しました。再検索してください。";
            }

        } catch (error) {
            DialogService.error(error.message || "保存に失敗しました。");
        } finally {
            busy = false;
            updateButtons();
        }
    }

    searchButton.addEventListener("click", search);
    saveButton.addEventListener("click", save);
    body.addEventListener("input", updateButtons);

    function conditionChanged() {
        if (!sameConditions()) {
            status.textContent = "検索条件を変更しました。検索してください。";
        }
        updateButtons();
    }

    company.addEventListener("change", conditionChanged);
    date.addEventListener("change", conditionChanged);

    // 荷主一覧を設定する
    busy = true;
    updateButtons();

    try {
        const clients = await getList(`${ENDPOINT}/clients`);

        for (const client of clients) {
            company.add(new Option(client.name, client.companyId));
        }
    } catch (error) {
        DialogService.error(error.message || "荷主一覧を取得できませんでした。");
    } finally {
        busy = false;
        updateButtons();
    }
}