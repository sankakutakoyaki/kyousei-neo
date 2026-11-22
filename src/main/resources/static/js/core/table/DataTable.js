"use strict"

import { TableModel } from "./TableModel.js";
import { renderTable } from "./tableRender.js";
import { filterFactory } from "../../util/filterFactory.js";

const defaultModel = {
    pageSize: 50,
    filters: {
        keyword: filterFactory.keyword()
    }
};

export class DataTable {
    constructor(config){
        this.disposed = false;
        this.fetchRequest = 0;
        this.eventAbort = new AbortController();
        this.tableId = config.tableId;
        this.columns = config.columns;
        this.idKey = config.idKey;
        this.footerId = config.footerId;
        this.controller = config.controller;
        this.checkable = config.checkable;
        this.rowClass = config.rowClass;
        this.onRendered = config.onRendered;
        this.onRowClick = config.onRowClick;
        this.onDoubleClick = config.onDoubleClick;
        this.currentRowId = null;
        this.buildParams = config.buildParams;
        this.buildCsvParams = config.buildCsvParams;
        this.repository = config.repository;
        // 表示機能
        this.infiniteScroll = config.infiniteScroll ?? true;
        this.pageTopButton = config.pageTopButton ?? true;

        this.canSave = config.canSave;        
        this.tableEl = document.getElementById(this.tableId);        
        const userModel = config.model || {};
        this.model = new TableModel({
            idKey: this.idKey,
            // デフォルト + 上書き
            ...defaultModel,
            ...userModel,
            filters: {
                ...defaultModel.filters,
                ...(userModel.filters || {})
            }
            // filters: userModel.filters ?? defaultModel.filters
        });
        if(config.data){
            this.model.setOrigin(config.data);
        }
        this.initEvents();
        // this.initInfiniteScroll();
        if(this.infiniteScroll){
            this.initInfiniteScroll();
        }
        this.initOutsideClick();
    }

    listen(target, type, handler){
        target?.addEventListener(type, handler, {signal: this.eventAbort.signal});
    }

    dispose(){
        this.disposed = true;
        this.fetchRequest++;
        this.eventAbort.abort();
    }

    // 状態操作
    setData(list){
        this.model.setOrigin(list);
    }

    // 初期表示
    async initData(){
        if(await this.fetch() === false)return;
        this.reload();
    }

    async fetch(){
        if(this.disposed) return false;
        if(!this.repository) return;

        const params = this.buildParams
            ? this.buildParams(this.controller)
            : {};
        const requestId = ++this.fetchRequest;
        try {
            const data = await this.repository.search(params);
            if(this.disposed || requestId !== this.fetchRequest) return false;
            this.model.setOrigin(data ?? []);
            return true;
        } catch(error) {
            if(this.disposed || requestId !== this.fetchRequest) return false;
            throw error;
        }
    }

    async deleteByIds(ids){
        if(!this.repository?.remove) return;

        const result = await this.repository.remove({ids});
        await this.refresh();
        return result;
    }

    async downloadCsvByIds(ids){
        if(!this.repository?.download) return;

        const params = {...(this.buildCsvParams ? this.buildCsvParams(): {}), ids};
        const result = await this.repository.download(params);
        await this.refresh();
        return result;
    }

    reload(){
        if(this.disposed) return;
        this.model.compute(this.controller.state);
        this.render();
    }

    async refresh(id = null){
        if(await this.fetch() === false)return this.model.originData;

        if(id){
            const index = this.model.originData.findIndex(
                item => String(item[this.idKey]) === String(id)
            );

            if(index >= 0){
                while(index >= this.model.pageSize){
                    this.model.pageSize += 50;
                }
            }
        }

        this.reload();

        if(id){
            requestAnimationFrame(() => {
                this.scrollToRow(id, "auto");
            });
        }
        return this.model.originData;
    }

    render(){
        if(this.disposed || !this.tableEl?.isConnected) return;
        renderTable(
            this.tableEl,
            {
                columns: this.columns,
                idKey: this.idKey,
                footerId: this.footerId,
                checkable: this.checkable,
                rowClass: this.rowClass,
                controller: this.controller,
                onRowClick: this.onRowClick,
                onDoubleClick: this.onDoubleClick,
                totalCount: this.model.getTotalCount(),
                filteredCount: this.model.getFilteredCount(),
                pageTopButton: this.pageTopButton
            },
            this.model.getViewData()
        );

        this.onRendered?.(this.tableEl,this.model.getViewData(),this);
        if(this.controller){
            this.controller.updateButtons();
        }
    }

    sort(field){
        this.model.toggleSort(field);
        this.reload();
    }

    hasSelection(){
        return this.model.getSelectedIds().length > 0;
    }

    getSelectedIds(){
        return this.model.getSelectedIds();
    }

    findOriginById(id){
        return this.model.findOriginById(id);
    }

    // イベント
    initEvents(){
        const table = this.tableEl.closest('.normal-table');
        if (!table) return;

        // ヘッダークリック（ソート）
        table.addEventListener("click",(e)=>{
            if(e.target.name === "all-chk-btn") return;

            const th = e.target.closest("th");
            if(!th) return;

            const field = th.dataset.field;
            if(field) this.sort(field);
        });

        table.addEventListener("click",(e)=>{
            if(e.target.name !== "all-chk-btn") return;
            
            const chkAll = e.target;
            const data = this.model.getData();
            if(chkAll.checked){
                data.forEach(v=>{
                    this.model.selected.add(v[this.idKey]);
                });
            }else{
                this.model.clearSelection();
            }
            this.reload();
        });

        // 行クリック
        this.listen(this.tableEl, "click",(e)=>{
            // checkbox判定
            const chk = e.target.closest('input[name="chk-box"]');
            if(chk){
                const id = Number(chk.dataset.id);
                this.model.toggleSelect(id);
                this.updateAllCheckState();
                this.controller?.updateButtons();
                return;
            }
            const row = e.target.closest("[data-id]");
            if(!row) return;
            // 選択解除
            this.tableEl.querySelectorAll(".selected").forEach(r => r.classList.remove("selected"));
            // 選択
            row.classList.add("selected");
            this.currentRowId = row.dataset.id;
            this.controller?.updateButtons();
            // 登録系スマホカードは1回タップで編集フォームを開く
            if (window.matchMedia("(max-width: 560px)").matches
                    && row.classList.contains("mobile-registration-card")
                    && this.onDoubleClick
                    && !e.target.closest("button, a, input, select, textarea")) {

                const item = this.model.findById(row.dataset.id);

                // フォームを開く前に行選択を解除
                row.classList.remove("selected");
                this.currentRowId = null;
                this.controller?.updateButtons();

                this.onDoubleClick(item, row, e);
                return;
            }
            if(this.onRowClick){
                const id = row.dataset.id;
                const item = this.model.findById(id);
                this.onRowClick(item, row, e);
            }
        });
        // ダブルクリックで編集画面を開く際は行選択を解除
        this.listen(this.tableEl, "dblclick", (e) => {
            const row = e.target.closest("[data-id]");
            if (!row || !this.onDoubleClick) return;

            const id = row.dataset.id;
            const item = this.model.findById(id);

            // クリックによる選択状態を解除
            this.tableEl.querySelectorAll(".selected").forEach(r => r.classList.remove("selected"));
            this.currentRowId = null;
            this.controller?.updateButtons();

            this.onDoubleClick(item, row, e);
        });
    }

    // 無限スクロール
    initInfiniteScroll(){
        const wrapper = this.tableEl.closest(".scroll-area");
        if(!wrapper) return;

        let loading = false;

        this.listen(wrapper, "scroll", () => {
            if(loading) return;

            const nearBottom =
                wrapper.scrollTop +
                wrapper.clientHeight >=
                wrapper.scrollHeight - 50;
            if(!nearBottom) return;

            loading = true;
            this.model.pageSize += 50;
            this.reload();
            requestAnimationFrame(() => {
                loading = false;
            });
        });
    }

    initOutsideClick(){
        this.listen(document, "click", (e) => {
            const table = this.tableEl.closest(".normal-table");
            if(table?.contains(e.target)) return;
            this.clearCurrentRow();
        });
    }

    scrollToRow(id, behavior = "smooth"){
        const row = this.tableEl.querySelector(`[data-id="${id}"]`);
        if(!row) return;

        row.scrollIntoView({
            behavior,
            block: "center"
        });
    }

    getCurrentRowId(){
        return this.currentRowId;
    }

    clearCurrentRow(){
        this.currentRowId = null;
        this.tableEl.querySelectorAll(".selected").forEach(r => r.classList.remove("selected"));
        this.controller?.updateButtons();
    }

    updateAllCheckState(){
        const table = this.tableEl.closest(".normal-table");
        if(!table) return;

        const allChk = table.querySelector('input[name="all-chk-btn"]');
        if(!allChk) return;

        const checks = [
            ...this.tableEl.querySelectorAll('input[name="chk-box"]')
        ];

        const checkedCount = checks.filter(chk => chk.checked).length;

        allChk.checked = checks.length > 0 && checkedCount === checks.length;
        allChk.indeterminate = checkedCount > 0 && checkedCount < checks.length;
    }
}