"use strict";

import { DialogService } from "../../core/ui/dialog/DialogService.js";

export class OrderCashPanel {

    constructor(root, formEl, itemList, workList, recyclePanel, onChanged) {
        this.root = root;
        this.itemList = itemList;
        this.workList = workList;
        this.recyclePanel = recyclePanel;
        this.onChanged = onChanged;

        this.paymentType = formEl.querySelector('[name="customer-payment-type"]');
        this.nameInput = root.querySelector("[data-discount-name]");
        this.amountInput = root.querySelector("[data-discount-amount]");
        this.tableBody = root.querySelector("[data-cash-discounts]");

        this.items = [];
        this.originalItems = [];
        this.readOnly = true;
        this.ready = false;

        root.querySelector("[data-cash-add]")
            .addEventListener("click", () => this.add());

        this.paymentType?.addEventListener("change", () => {
            this.renderAmounts();
        });
    }

    // 伝票を開いたときの初期化
    init(data, readOnly = false) {
        this.ready = false;

        let rows = [];

        if (data?.orderId) {
            const json = data.cashDiscountsJson;

            if (json == null) {
                throw new Error("値引き明細を取得できませんでした。");
            }

            rows = typeof json === "string" ? JSON.parse(json) : json;

            if (!Array.isArray(rows)) {
                throw new Error("値引き明細の形式が不正です。");
            }
        }

        this.items = structuredClone(rows);
        this.originalItems = structuredClone(rows);
        this.readOnly = readOnly;

        this.nameInput.value = "";
        this.amountInput.value = "";

        this.root.querySelector("[data-cash-editor]").hidden = readOnly;

        this.ready = true;
        this.render();
    }

    // 値引き追加
    add() {
        if (!this.ready || this.readOnly) return;

        const name = this.nameInput.value.trim();
        const amount = Number(this.amountInput.value);

        if (!name) {
            DialogService.error("値引き内容を入力してください。");
            return;
        }

        if (!Number.isInteger(amount) || amount < 1 || amount > 2147483647) {
            DialogService.error("値引き金額を確認してください。");
            return;
        }

        if (this.items.length >= 100) {
            DialogService.error("値引きは100件以内で登録してください。");
            return;
        }

        const totals = this.calculate();

        if (BigInt(amount) > totals.expected) {
            DialogService.error("値引き金額が集金対象額を超えています。");
            return;
        }

        this.items.push({
            discountName: name,
            discountAmount: amount
        });

        this.nameInput.value = "";
        this.amountInput.value = "";
        this.nameInput.focus();

        this.render();
        this.onChanged?.();
    }

    // 値引き削除
    remove(index) {
        if (!this.ready || this.readOnly) return;

        this.items.splice(index, 1);
        this.render();
        this.onChanged?.();
    }

    getItems() {
        return structuredClone(this.items);
    }

    hasChanges() {
        return this.ready
            && JSON.stringify(this.items) !== JSON.stringify(this.originalItems);
    }

    reset() {
        this.items = structuredClone(this.originalItems);
        this.nameInput.value = "";
        this.amountInput.value = "";
        this.render();
    }

    close() {
        this.ready = false;
    }

    // 集金対象の金額を計算する
    calculate() {
        const collect = this.paymentType?.value === "COLLECT";
        const integer = value => BigInt(value ?? 0);

        const items = collect
            ? this.itemList.getItems().reduce((sum, item) =>
                sum + integer(item.itemPayment) * integer(item.itemQuantity), 0n)
            : 0n;

        const works = this.workList.getItems().reduce((sum, work) => {
            const paymentType = work.paymentType || "ORDER_DEFAULT";

            const target = paymentType === "CASH"
                || (paymentType === "ORDER_DEFAULT" && collect);

            return target
                ? sum + integer(work.orderWorkPrice) * integer(work.orderWorkQuantity)
                : sum;
        }, 0n);

        const recycles = (this.recyclePanel?.getItems() ?? [])
            .filter(item => item.paymentType === "CASH")
            .reduce((sum, item) =>
                sum + integer(item.recyclingFee), 0n);

        const discounts = this.items.reduce((sum, item) =>
            sum + integer(item.discountAmount), 0n);

        return {
            items,
            works,
            recycles,
            discounts,
            expected: items + works + recycles - discounts
        };
    }

    // 集金内訳の表示
    renderAmounts() {
        if (!this.ready) return;

        const totals = this.calculate();

        for (const [key, amount] of Object.entries(totals)) {
            const el = this.root.querySelector(`[data-cash-total="${key}"]`);
            if (!el) continue;

            const value = key === "discounts" ? -amount : amount;

            el.textContent = `${value.toLocaleString("ja-JP")} 円`;
        }

        this.root.classList.toggle(
            "order-cash-invalid", totals.expected < 0n
        );
    }

    // 値引き一覧の表示
    render() {
        if (!this.ready) return;

        this.tableBody.replaceChildren();

        this.items.forEach((item, index) => {
            const tr = document.createElement("tr");
            const name = document.createElement("td");
            const amount = document.createElement("td");
            const action = document.createElement("td");

            name.textContent = item.discountName;

            amount.className = "text-right";
            amount.textContent = Number(item.discountAmount)
                .toLocaleString("ja-JP");

            if (!this.readOnly) {
                const button = document.createElement("button");

                button.type = "button";
                button.classList.add("img-btn", "discount-dust");
                button.title = "削除";
                button.setAttribute("aria-label", "値引き明細を削除");

                const img = document.createElement("img");
                img.src = "/icons/dust.png";
                img.alt = "";
                button.append(img);
                button.addEventListener("click", () => this.remove(index));

                action.append(button);
            }

            tr.append(name, amount, action);
            this.tableBody.append(tr);
        });

        this.renderAmounts();
    }
}