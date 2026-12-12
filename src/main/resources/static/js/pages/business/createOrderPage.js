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
import { OrderPhotoPanel } from "../../components/order/OrderPhotoPanel.js";
import { OrderOutcomeDialog } from "../../components/order/OrderOutcomeDialog.js";
import { AttachmentManager } from "../../components/attachment/AttachmentManager.js";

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
                if(!form) return;
                const formEl = document.getElementById(form.formId);
                if(!formEl || !form.itemList) return;
                addOrderItem(form, formEl, form.itemList);
            },
            "add-order-work": async (controller) => {
                const form = controller.getActiveForm();
                if (!form) return;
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
    let photos;
    let outcomeDialog;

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
            itemList.init(items, form);
            workList.init(works, form);
            const title = formEl.querySelector(".dialog-header > span");
            if (title) title.textContent = isMobileReadOnly(controller.key) ? "受注詳細（閲覧）" : "受注編集";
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

            // 完了済み伝票の名称を表示する
            renderCompletionNames(formEl, data);

            // 結果・キャンセルボタンを初期化する
            const outcomeButton = formEl.querySelector("[data-order-outcome-open]");
            if (outcomeButton) {
                outcomeButton.hidden = !data?.orderId || isMobileReadOnly(controller.key);
                if (!outcomeDialog) {
                    outcomeDialog = new OrderOutcomeDialog(
                        document.querySelector("[data-order-outcome-dialog]"),
                        async () => {
                            DialogService.close(form.formId);
                            await controller.refresh();
                        }
                    );
                    outcomeButton.addEventListener("click", () => {
                        if (form.hasChanges() || itemList.hasChanges() || workList.hasChanges()) {
                            DialogService.info("編集中の内容を保存するか、受注詳細を開き直してから操作してください。");
                            return;
                        }
                        void outcomeDialog.open(form.currentEntity);
                    });
                }
            }

            // 写真パネルを初期化する
            const photoRoot = formEl.querySelector("[data-order-photo-panel]");
            if (photoRoot) {
                photos ??= new OrderPhotoPanel(photoRoot);
                await photos.open(data?.orderId, data?.visitDate || data?.lastWorkDate || "");
            }
            if (!canApply()) return;

            attachmentManager ??= new AttachmentManager(formEl?.querySelector("[data-attachment-manager]"));
            await attachmentManager.open(data?.orderId);
        },
        buildAdditionalPayload: () => ({
            ...(form.currentEntity?.ocrLogId ? { ocrLogId: form.currentEntity.ocrLogId } : {}),
            items: itemList.getItems(),
            works: workList.getItems()
        }),
        hasAdditionalChanges: () => {
            return (
                itemList.hasChanges() ||
                workList.hasChanges()
            );
        },
        resetAdditional: () => {
            itemList.reset();
            workList.reset();
        },
        onClose: () => {
            historyList?.close();
            photos?.close();
            form.finishOcrReview?.();
        },
        afterSave: async (id) => {
            form.finishOcrReview?.(id);
            await controller.refresh(id);
        }
    });
    form.itemList = itemList;
    form.workList = workList;
    return form;
};

// 完了済み伝票は保存時の名称を変更不可で表示する
function renderCompletionNames(formEl, data) {
    const completed = !!data?.orderId
        && (data?.displayOrderStatus ?? data?.orderStatus) === "COMPLETED";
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
    clearInputs(form, ["jan-code", "item-name", "item-maker", "item-model", "item-quantity"], "jan-code");
}

function clearOrderWorkInput(form) {
    clearInputs(form, ["order-work-code", "order-work-name", "order-work-price", "order-work-quantity"], "order-work-code");
}

function addOrderItem(formController, formEl, itemList) {
    const quantity = getValue(formEl, "item-quantity");
    const item = {
        janCode: getValue(formEl, "jan-code"),
        itemMaker: getValue(formEl, "item-maker"),
        itemName: getValue(formEl, "item-name"),
        itemModel: getValue(formEl, "item-model"),
        itemQuantity: quantity ? Number(quantity) : 1
    };
    if (!item.itemName) {
        DialogService.error("商品名を入力してください");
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
        orderWorkQuantity: quantity ? Number(quantity) : 1
    };
    if (!work.orderWorkName) {
        DialogService.error("作業名を入力してください");
        return;
    }
    workList.add(work);
    clearOrderWorkInput(formEl);
    formController.updateSubmitState();
}
