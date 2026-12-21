"use strict";

import { DataTable } from "../../../core/table/DataTable.js";
// import { filterFactory } from "../../../util/filterFactory.js";
import { createOrderItemFormListColumns } from "./columns.js";

export function createOrderItemFormListController() {
    const controller = {
        key: "orderItemList",
        state: {
            filters: {}
        },
        items: [],
        originalItems: [],
        table: null,
        readOnly: false,

        // init(initialItems = []) {
        init(initialItems = [], formController = null, readOnly = false) {
            this.formController = formController;
            this.readOnly = readOnly;

            this.items = structuredClone(initialItems).map(item => ({
                ...item,
                _tempId: item._tempId ?? crypto.randomUUID()
            }));

            this.originalItems = structuredClone(this.items);

            this.table = new DataTable({
                controller: this,
                tableId: "table-11",
                footerId: null,
                columns: createOrderItemFormListColumns(this),
                idKey: "_tempId",
                checkable: false,
                data: this.items,
                model: {
                    filters: {}
                },
                pageTopButton: false,
                infiniteScroll: false,
            });

            this.initEvents();
            this.table.reload();
        },

        add(item) {
            if (this.readOnly) return;

            const newItem = {
                ...structuredClone(item),
                _tempId: crypto.randomUUID()
            };

            this.items.push(newItem);

            this.table.setData(this.items);
            this.table.reload();
            this.onChanged?.();
        },

        remove(id) {
            if (this.readOnly) return;

            this.items = this.items.filter(
                item => String(item._tempId) !== String(id)
            );

            this.table.setData(this.items);
            this.table.reload();
            this.onChanged?.();

            this.formController?.setSubmitEnabled(
                this.formController.canSubmit()
            );
        },

        getItems() {
            return structuredClone(this.items);
        },

        hasChanges() {
            const normalizeItems = (items) => {
                return items.map(item => {
                    const copy = structuredClone(item);
                    delete copy._tempId;
                    return copy;
                });
            };

            return JSON.stringify(normalizeItems(this.items))
                !== JSON.stringify(normalizeItems(this.originalItems));
        },

        reset() {
            this.items = structuredClone(this.originalItems);

            this.table.setData(this.items);
            this.table.reload();
            this.onChanged?.();
        },

        initEvents() {
            const table = document.getElementById("table-11");

            if (!table || this._eventsInitialized) return;

            table.addEventListener("click", (e) => {

                const button =
                    e.target.closest('[data-action="delete-order-item"]');

                if (!button) return;

                e.preventDefault();
                e.stopPropagation();

                this.remove(button.dataset.id);
            });

            this._eventsInitialized = true;
        },

        updateButtons() {
        }
    };

    return controller;
}