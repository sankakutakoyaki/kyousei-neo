"use strict"

import { OrderPhotoPanel } from "../../../components/order/OrderPhotoPanel.js";
import { initCommon } from "../../../bootstrap/initPage.js";
import { initPageCache } from "../../../bootstrap/initPageCache.js";
import { createOrderListColumns } from "./columns.js";
import { registerController } from "../../../application/controllerRegistry.js";
import { initParentChildLink } from "../../../util/link.js";
import { getToday } from "../../../util/time.js";
import { toExclusiveDate } from "../../../util/date.js";
import { createOrderPage } from "../createOrderPage.js";
import { initOrderPdfImport } from "./orderPdfImport.js";

export async function init() {
    await initCommon();
    await initPageCache("/api/order/init/cache");

    // tab1
    const list = orderListPage();
    registerController("orderList", list);
    list.init();
    await list.executeAction("search");
    // PDF取込
    initOrderPdfImport();
    initParentChildLink();    
    const gallery = new OrderPhotoPanel(document.querySelector("#order-photo-gallery [data-order-photo-panel]"));
    document.querySelector('[data-tab="order-photo-gallery"]').addEventListener("click",()=>void gallery.open());
}

export const orderListPage = () =>
    createOrderPage({
        key: "orderList",
        idKey: "orderId",
        components: {combo: true, input: true},
        tableId: "table-01",
        footerId: "footer-01",
        formId: "form-01",
        columns: createOrderListColumns(),
        submitText: "保存",
        cancelText: "キャンセル",
        onInit: () => {
            const today = getToday();
            const from = document.getElementById("date-from01");
            const to = document.getElementById("date-to01");

            if (from && !from.value) {
                from.value = today;
            }

            if (to && !to.value) {
                to.value = today;
            }
        },
        buildParams: () => {
            const cate = document.getElementById("category01")?.value;
            const from = document.getElementById("date-from01")?.value;
            const to = document.getElementById("date-to01")?.value;
            const primeConstractorId = document.getElementById("primeConstractor01")?.value;
            const primeConstractorOfficeId = document.getElementById("primeConstractorOffice01")?.value;
            return {
                state: APP.cache.common.state.INITIAL,
                compState: APP.cache.common.state.COMPLETE,
                ownOfficeId: document.getElementById("order-own-office")?.value || null,
                category: cate,
                orderStatusFilter: document.getElementById("order-status-filter")?.value || "INCOMPLETE",
                primeConstractorId: primeConstractorId,
                primeConstractorOfficeId: primeConstractorOfficeId,
                dateFrom: from,
                dateTo: toExclusiveDate(to)
            };
        },
        buildCsvParams: () => ({
            state: APP.cache.common.state.INITIAL
        }),
        actions: {
            "view-order": async (controller, button) => {
                await controller.openForm("detail", Number(button.dataset.id), {bulkMode: false});
            },
            search: async (controller) => {await controller.refresh();},
            orderChanged: async (controller) => {await controller.refresh();}
        },
    });
