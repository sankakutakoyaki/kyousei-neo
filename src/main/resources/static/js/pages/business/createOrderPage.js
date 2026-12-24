"use strict";

import { isMobileReadOnly } from "../../core/access/mobileReadOnly.js";

import { createCrudPage } from "../../core/page/createCrudPage.js";
import { OrderRepository } from "../../repositories/business/order/OrderRepository.js";
import { FormController } from "../../application/FormController.js";
import { createOrderItemFormListController } from "./order/orderItemList.js";
import { createOrderWorkFormListController } from "./order/orderWorkList.js";
import { DialogService } from "../../core/ui/dialog/DialogService.js";
import { OrderHistoryList } from "../../components/order/OrderHistoryList.js";
import { orderAssigneesText } from "../../components/order/orderAssignees.js";
import { OrderOutcomeDialog } from "../../components/order/OrderOutcomeDialog.js";
import { AttachmentManager } from "../../components/attachment/AttachmentManager.js";
import { OrderCashPanel } from "../../components/order/OrderCashPanel.js";
import { OrderRecyclePanel } from "../../components/order/OrderRecyclePanel.js";

export function createOrderPage(config) {
    const defaultForms = {
        detail: {
            create: (controller) => createOrderForm(controller, {
                formId: config.formId,
                afterSave: config.afterSave,
                submitText: config.submitText,
                cancelText: config.cancelText
            })
        }
    };
    return createCrudPage({
        key: config.key,
        defaultFormName: config.defaultFormName,
        components: config.components,
        onInit: config.onInit,
        conditions: config.conditions,
        tableId: config.tableId,
        footerId: config.footerId,
        formId: config.formId,
        idKey: "orderId",
        repository: OrderRepository,
        columns: config.columns,
        submitText: config.submitText,
        cancelText: config.cancelText,
        rowClass: config.rowClass,
        buildParams: config.buildParams,
        buildCsvParams: config.buildCsvParams,
        model: config.model,
        canSave: config.canSave,
        checkable: config.checkable,
        forms: config.forms ?? {
            [config.defaultFormName ?? "detail"]:
                defaultForms[config.defaultFormName ?? "detail"]
        },
        onDeleted: config.onDeleted,
        actions: {
            ...config.actions,
            "add-order-item": async (controller) => {
                const form = controller.getActiveForm();
                if (!form || form.itemList?.readOnly) return;
                const formEl = document.getElementById(form.formId);
                if (!formEl || !form.itemList) return;
                addOrderItem(form, formEl, form.itemList);
            },
            "add-order-work": async (controller) => {
                const form = controller.getActiveForm();
                if (!form || form.workList?.readOnly) return;
                const formEl = document.getElementById(form.formId);
                if (!formEl || !form.workList) return;
                addOrderWork(form, formEl, form.workList);
            }
        },
    });
}

const createOrderForm = (controller, options = {}) => {
    const itemList = createOrderItemFormListController();
    const workList = createOrderWorkFormListController();
    let attachmentManager;
    let historyList;
    let outcomeDialog;
    let cashPanel;
    let recyclePanel;

    const form = new FormController({
        controller,
        formId: options.formId,
        key: "orderId",
        idKey: "orderId",
        trackInitialState: true,
        submitText: options.submitText,
        cancelText: options.cancelText,
        repository: OrderRepository,
        inheritFilters: data => !data?.ocrLogId,
        changeTargetSelector: "#tab-11",
        validInputSelector: "#tab-11",
        buildParams: (id) => ({
            state: APP.cache.common.state.INITIAL,
            orderId: id
        }),
        onOpen: async (data, currentForm, canApply) => {
            cashPanel?.close();
            const formEl = document.getElementById(form.formId);
            historyList ??= new OrderHistoryList(formEl?.querySelector("[data-order-history]"),
                formEl?.querySelector("[data-order-history-tab]"));
            historyList.open(data?.orderId, canApply);
            let items = data?.items ?? [];
            let works = data?.works ?? [];
            if (data?.orderId) {
                items = await OrderRepository.findItems({ state: APP.cache.common.state.INITIAL, orderId: data.orderId });
                if (!canApply()) return;
                works = await OrderRepository.findWorks({ state: APP.cache.common.state.INITIAL, orderId: data.orderId });
            }
            if (!canApply()) return;

            // 伝票の状態に応じて編集を制限する
            const completed = isCompletedOrder(data);
            const locked = isLockedOrder(data);
            currentForm.readOnly = currentForm.readOnly || locked;
            const readOnly = completed || currentForm.readOnly || isMobileReadOnly(controller.key);

            // 閲覧専用時は明細の編集欄を非表示にする
            formEl.classList.toggle("order-lines-readonly", readOnly);

            itemList.init(items, form, readOnly);
            workList.init(works, form, readOnly);

            itemList.init(items, form, readOnly);
            workList.init(works, form, readOnly);

            // リサイクルタブを初期化する
            const recycleRoot = formEl.querySelector("[data-order-recycle-panel]");
            if (recycleRoot) {
                recyclePanel ??= new OrderRecyclePanel(
                    recycleRoot,
                    () => {
                        cashPanel?.renderAmounts();
                        form.updateSubmitState();
                    }
                );
                recyclePanel.init(data, readOnly);
            }

            // 集金タブを初期化する
            const cashRoot = formEl.querySelector("[data-order-cash-panel]");
            if (cashRoot) {
                cashPanel ??= new OrderCashPanel(
                    cashRoot,
                    formEl,
                    itemList,
                    workList,
                    recyclePanel,
                    () => form.updateSubmitState()
                );
                cashPanel.init(data, readOnly);
            }

            const title = formEl.querySelector(".dialog-header > span");
            if (title) {
                title.textContent = completed ? "受注詳細（完了）"
                    : data?.orderStatus === "AWAITING_SETTLEMENT" ? "受注詳細（精算待ち）"
                        : data?.orderStatus === "CANCELLED" ? "受注詳細（キャンセル済み）"
                            : readOnly ? "受注詳細（閲覧）" : "受注編集";
            }
            const source = formEl.querySelector("[data-ocr-source]");
            if (source) {
                source.hidden = !data?.ocrLogId;
                source.querySelector("a").href = data?.orderImportId ? `/api/order/import/${encodeURIComponent(data.orderImportId)}/file` : "#";
                source.querySelector("span").textContent = data?.ocrDateWarning || "原本と照合して保存してください。";
            }
            const postal = formEl.querySelector('[name="postal-code"]');
            if (postal) postal.dataset.lastId = postal.value.trim();

            // 配送・工事担当者を表示する
            const assignees = formEl.querySelector("[data-order-assignees]");
            if (assignees) assignees.textContent = orderAssigneesText(data);

            // 完了済み伝票の名称表示と編集制限
            renderCompletionNames(formEl, data);
            applyCompletedView(formEl, completed);

            // 結果・キャンセルボタンを初期化する
            const outcomeButton = formEl.querySelector("[data-order-outcome-open]");
            if (outcomeButton) {
                const awaiting = data?.orderStatus === "AWAITING_SETTLEMENT";
                const mobile = isMobileReadOnly(controller.key);

                outcomeButton.hidden = true;
                outcomeButton.textContent = awaiting ? "結果取消" : "結果報告";

                if (data?.orderId && !mobile) {
                    if (awaiting) {
                        try {
                            const allowed = await OrderOutcomeDialog.canReopen(data.orderId);
                            if (!canApply()) return;
                            outcomeButton.hidden = !allowed;
                        } catch {
                            outcomeButton.hidden = true;
                        }
                    } else {
                        outcomeButton.hidden = completed || currentForm.readOnly;
                    }
                }
                if (!outcomeDialog) {
                    outcomeDialog = new OrderOutcomeDialog(
                        document.querySelector("[data-order-outcome-dialog]"),
                        async () => {
                            DialogService.close(form.formId);
                            await controller.refresh();
                        }
                    );
                    outcomeButton.addEventListener("click", () => {
                        const entity = form.currentEntity;
                        const awaiting = entity?.orderStatus === "AWAITING_SETTLEMENT";

                        if (!awaiting && (
                            form.hasChanges() || itemList.hasChanges() ||
                            workList.hasChanges() || cashPanel?.hasChanges() ||
                            recyclePanel?.hasChanges()
                        )) {
                            DialogService.info("編集中の内容を保存するか、受注詳細を開き直してください。");
                            return;
                        }

                        void outcomeDialog.open(entity, () =>
                            form.currentEntity === entity && !form.isHidden()
                        );
                    });
                }
            }

            if (!canApply()) return;

            attachmentManager ??= new AttachmentManager(formEl?.querySelector("[data-attachment-manager]"));
            attachmentManager.baseReadOnly = readOnly;
            await attachmentManager.open(data?.orderId);
        },
        buildAdditionalPayload: () => {
            // 完了済み伝票では明細を送信しない
            if (isCompletedOrder(form.currentEntity)) return {};

            return {
                ...(form.currentEntity?.ocrLogId
                    ? { ocrLogId: form.currentEntity.ocrLogId } : {}),
                items: itemList.getItems(),
                works: workList.getItems(),
                ...(recyclePanel?.hasChanges()
                    ? { recycles: recyclePanel.getItems() } : {}),
                ...(cashPanel?.ready
                    ? { discounts: cashPanel.getItems() } : {})
            };
        },
        // 完了済み伝票では備考のみ保存する
        beforeSave: (payload) => {
            if (!isCompletedOrder(form.currentEntity)) return;

            const remarks = document.getElementById("remarks11").value;
            const orderId = form.currentEntity.orderId;
            const version = form.currentEntity.version;

            Object.keys(payload).forEach(key => delete payload[key]);
            Object.assign(payload, { orderId, version, remarks });
        },
        hasAdditionalChanges: () => {
            return (
                itemList.hasChanges() ||
                workList.hasChanges() ||
                !!recyclePanel?.hasChanges() ||
                !!cashPanel?.hasChanges()
            );
        },

        resetAdditional: () => {
            itemList.reset();
            workList.reset();
            recyclePanel?.reset();
            cashPanel?.reset();
        },
        onClose: () => {
            historyList?.close();
            cashPanel?.close();
            recyclePanel?.close();
            form.finishOcrReview?.();
        },
        afterSave: async (id) => {
            form.finishOcrReview?.(id);
            await controller.refresh(id);
        }
    });
    form.itemList = itemList;
    form.workList = workList;

    // 商品・作業の変更時に集金金額を再計算する
    itemList.onChanged = () => cashPanel?.renderAmounts();
    workList.onChanged = () => cashPanel?.renderAmounts();

    return form;
};

// 一覧・詳細で使用する完了状態を判定する
function isCompletedOrder(data) {
    return !!data?.orderId
        && (data?.displayOrderStatus ?? data?.orderStatus) === "COMPLETED";
}

// 精算待ち・キャンセル済み伝票は閲覧専用とする
function isLockedOrder(data) {
    return !!data?.orderId
        && ["AWAITING_SETTLEMENT", "CANCELLED"].includes(data?.orderStatus);
}

// 完了済み伝票は保存時の名称を変更不可で表示する
function renderCompletionNames(formEl, data) {
    const completed = isCompletedOrder(data);
    const hasSnapshot = Number(data?.hasCompletionNames) === 1;

    // 未完了時は編集用コンボボックスを表示する
    formEl.querySelectorAll("[data-order-client-editor]").forEach(el => {
        el.classList.toggle("none", completed);
    });

    // 完了時は名称表示専用の入力欄を表示する
    formEl.querySelectorAll("[data-order-completion-names]").forEach(el => {
        el.classList.toggle("none", !completed);
    });

    formEl.querySelectorAll("[data-order-completion-name]").forEach(el => {
        const key = el.dataset.orderCompletionName;
        el.value = completed ? (data?.[key] || "-----") : "";
    });

    // 名称記録がない旧伝票では現在の名称と明示する
    const label = formEl.querySelector("[data-order-completion-names] label");
    if (label) {
        label.textContent = hasSnapshot
            ? "小売業者（完了時）" : "小売業者（現在）";
    }
}

// 完了済み伝票の基本情報を閲覧専用にする
function applyCompletedView(formEl, completed) {
    if (completed) applyCompletedView(formEl, false);
    formEl.classList.toggle("order-completed-view", completed);

    // 基本情報は備考を除いて変更不可にする
    formEl.querySelectorAll(
        "#tab-11 input:not([type='hidden']), #tab-11 textarea, #tab-11 select"
    ).forEach(el => {
        if (el.name === "remarks" || el.hasAttribute("data-order-completion-name")) return;

        if (completed) {
            el.dataset.completedLocked = "true";

            if (el instanceof HTMLSelectElement) {
                el.dataset.completedTabindex = el.getAttribute("tabindex") ?? "";
                el.tabIndex = -1;
                el.setAttribute("aria-disabled", "true");
            } else {
                el.dataset.completedReadOnly = String(el.readOnly);
                el.readOnly = true;
            }
        } else if (el.dataset.completedLocked === "true") {
            if (el instanceof HTMLSelectElement) {
                const tabindex = el.dataset.completedTabindex;
                if (tabindex) el.setAttribute("tabindex", tabindex);
                else el.removeAttribute("tabindex");
                el.removeAttribute("aria-disabled");
                delete el.dataset.completedTabindex;
            } else {
                el.readOnly = el.dataset.completedReadOnly === "true";
                delete el.dataset.completedReadOnly;
            }
            delete el.dataset.completedLocked;
        }
    });
}

function getValue(form, name) {
    return form.querySelector(`[name="${name}"]`)?.value?.trim() ?? "";
}

function clearInputs(form, names, focusName) {
    names.forEach(name => {
        const el = form.querySelector(`[name="${name}"]`);
        if (el) { el.value = ""; }
    });
    form.querySelector(`[name="${focusName}"]`)?.focus();
}

function clearOrderItemInput(form) {
    clearInputs(form, [
        "jan-code", "item-name", "item-maker", "item-model",
        "item-quantity", "item-payment"
    ], "jan-code");
}

function clearOrderWorkInput(form) {
    clearInputs(form, [
        "order-work-code",
        "order-work-name",
        "order-work-price",
        "order-work-quantity"
    ], "order-work-code");
}

// 数量・金額がSQL Serverのint型で扱える整数か確認する
function isValidOrderInteger(value, minimum = 0) {
    return Number.isInteger(value)
        && value >= minimum
        && value <= 2147483647;
}

function addOrderItem(formController, formEl, itemList) {
    const quantity = getValue(formEl, "item-quantity");
    const payment = getValue(formEl, "item-payment");

    const item = {
        janCode: getValue(formEl, "jan-code"),
        itemMaker: getValue(formEl, "item-maker"),
        itemName: getValue(formEl, "item-name"),
        itemModel: getValue(formEl, "item-model"),
        itemQuantity: quantity ? Number(quantity) : 1,
        itemPayment: payment ? Number(payment) : 0
    };

    if (!item.itemName) {
        DialogService.error("商品名を入力してください");
        return;
    }

    if (!isValidOrderInteger(item.itemQuantity, 1)
        || !isValidOrderInteger(item.itemPayment)) {
        DialogService.error("商品単価・数量を確認してください");
        return;
    }

    itemList.add(item);
    clearOrderItemInput(formEl);
    formController.updateSubmitState();
}

function addOrderWork(formController, formEl, workList) {
    const price = getValue(formEl, "order-work-price");
    const quantity = getValue(formEl, "order-work-quantity");

    const work = {
        orderWorkCode: getValue(formEl, "order-work-code"),
        orderWorkName: getValue(formEl, "order-work-name"),
        orderWorkPrice: price ? Number(price) : 0,
        orderWorkQuantity: quantity ? Number(quantity) : 1,
        paymentType: "ORDER_DEFAULT"
    };

    if (!work.orderWorkName) {
        DialogService.error("作業名を入力してください");
        return;
    }

    if (!isValidOrderInteger(work.orderWorkQuantity, 1)
        || !isValidOrderInteger(work.orderWorkPrice)) {
        DialogService.error("作業単価・数量を確認してください");
        return;
    }

    workList.add(work);
    clearOrderWorkInput(formEl);
    formController.updateSubmitState();
}