"use strict";
import { AttachmentRepository } from "../../repositories/attachment/AttachmentRepository.js";
import { DialogService } from "../../core/ui/dialog/DialogService.js";

export class AttachmentManager {
    constructor(root, {
        parentType = "ORDER", readOnly = false, assigned = false
    } = {}) {
        this.root = root;
        this.parentType = parentType;
        this.parentId = null;
        this.assignmentId = null;
        this.groups = [];
        this.activeGroupId = null;
        this.openGroupIds = new Set();

        this.assigned = assigned;
        this.baseReadOnly = readOnly;
        this.readOnly = readOnly || assigned;
        this.deletableFileIds = new Set();

        this.loadVersion = 0;
        this.contextVersion = 0;
        this.busy = false;
        this.viewer = null;

        this.toolbar = root?.querySelector(".attachment-toolbar");
        this.createButton = root?.querySelector(
            '[data-attachment-action="create-group"], [data-attachment-action="create-assigned-group"]'
        );
        this.groupsEl = root?.querySelector("[data-attachment-groups]");
        this.emptyEl = root?.querySelector("[data-attachment-empty]");
        this.fileInput = root?.querySelector("[data-attachment-files]");
        this.cameraInput = root?.querySelector("[data-attachment-camera]");

        this.bind();
    }

    bind() {
        if (!this.root || this.root.dataset.initialized) return;

        this.root.dataset.initialized = "true";

        this.createButton?.addEventListener("click", () => this.createGroup());
        this.fileInput?.addEventListener("change",
            () => this.handleFiles(this.fileInput.files));
        this.cameraInput?.addEventListener("change",
            () => this.handleFiles(this.cameraInput.files));
    }

    async open(parentId, assignmentId = null) {
        const nextParentId = Number(parentId) || null;

        if (this.parentId !== nextParentId ||
            this.assignmentId !== assignmentId) {
            this.openGroupIds.clear();
        }

        this.loadVersion++;
        this.contextVersion++;
        this.viewer?.remove();
        this.viewer = null;

        this.parentId = nextParentId;
        this.assignmentId = assignmentId;
        this.activeGroupId = null;
        this.groups = [];
        this.busy = false;
        this.readOnly = this.baseReadOnly || this.assigned;
        this.deletableFileIds.clear();

        this.groupsEl.replaceChildren();
        this.updateControls();

        if (!this.parentId) {
            this.render();
            return;
        }

        if (this.assigned &&
            (!Number.isSafeInteger(assignmentId) || assignmentId <= 0)) {
            throw new Error("配車割当を確認できません。");
        }

        this.emptyEl.classList.add("none");
        await this.refresh();
    }

    // 添付一覧と操作権限を取得する
    async refresh() {
        const version = ++this.loadVersion;
        if (!this.parentId) return;

        try {
            const [groups, permissions] = await Promise.all([
                AttachmentRepository.groups(
                    this.parentType, this.parentId, this.assignmentId
                ),
                this.assigned
                    ? AttachmentRepository.assignedPermissions(
                        this.parentId, this.assignmentId
                    )
                    : Promise.resolve(null)
            ]);

            if (version !== this.loadVersion || !this.root.isConnected) return;

            this.groups = groups;
            this.readOnly = this.baseReadOnly ||
                (this.assigned && permissions?.writable !== true);

            this.deletableFileIds = new Set(
                (permissions?.deletableFileIds ?? []).map(Number)
            );

            this.render();
            this.updateControls();
        } catch (error) {
            if (version !== this.loadVersion || !this.root.isConnected) return;

            if (this.assigned) {
                this.readOnly = true;
                this.deletableFileIds.clear();
                this.render();
                this.updateControls();
            }

            throw error;
        }
    }

    close() {
        this.loadVersion++;
        this.contextVersion++;
        this.viewer?.remove();
        this.viewer = null;

        this.parentId = null;
        this.assignmentId = null;
        this.activeGroupId = null;
        this.groups = [];
        this.busy = false;
        this.readOnly = this.baseReadOnly || this.assigned;
        this.deletableFileIds.clear();
        this.openGroupIds.clear();

        this.groupsEl.replaceChildren();
        this.emptyEl.classList.add("none");
        this.updateControls();
    }

    // 配車割当を含むファイルURL
    contentUrl(fileId, download = false) {
        return AttachmentRepository.contentUrl(
            fileId, download, this.assignmentId
        );
    }

    render() {
        this.emptyEl.classList.toggle("none", Boolean(this.parentId));
        this.groupsEl.replaceChildren();
        for (const group of this.groups) this.groupsEl.append(this.renderGroup(group));
        if (this.parentId && !this.groups.length) {
            const p = document.createElement("p"); p.className = "attachment-empty";
            p.textContent = this.readOnly
                ? "添付ファイルはありません。"
                : "フォルダはまだありません。「＋ フォルダ」から作成してください。";
            this.groupsEl.append(p);
        }
    }

    renderGroup(group) {
        const section = document.createElement("section");
        section.className = "attachment-group";

        const header = document.createElement("header");
        header.className = "attachment-group-header";

        const expanded = this.openGroupIds.has(group.attachmentGroupId);

        const title = document.createElement("button");
        title.type = "button";
        title.className = "attachment-group-toggle";
        title.setAttribute("aria-expanded", String(expanded));

        const chevron = document.createElement("span");
        chevron.className = "attachment-group-chevron";
        chevron.textContent = "›";

        const folder = document.createElement("span");
        folder.textContent = "📁";

        const label = document.createElement("strong");
        label.textContent = `${group.groupName} (${group.files.length})`;

        title.append(chevron, folder, label);
        header.append(title);

        // 編集可能な場合のみ操作ボタンを表示
        if (!this.readOnly) {
            const actions = document.createElement("div");
            actions.className = "attachment-group-actions";

            actions.append(
                this.button("ファイル追加", () => this.chooseFiles(group.attachmentGroupId)),
                this.button("📷 撮影", () => this.takePhoto(group.attachmentGroupId))
            );

            // フォルダの編集・削除は事務側のみ
            if (!this.assigned) {
                actions.append(
                    this.button("名前変更", () => this.renameGroup(group)),
                    this.button("削除", () => this.deleteGroup(group))
                );
            }

            header.append(actions);
        }

        section.append(header);

        const body = document.createElement("div");
        body.className = "attachment-group-body";
        body.classList.toggle("none", !expanded);

        // フォルダの開閉
        title.addEventListener("click", () => {
            const isOpen = this.openGroupIds.has(group.attachmentGroupId);

            if (isOpen) {
                this.openGroupIds.delete(group.attachmentGroupId);
            } else {
                this.openGroupIds.add(group.attachmentGroupId);
            }

            body.classList.toggle("none", isOpen);
            title.setAttribute("aria-expanded", String(!isOpen));
        });

        // 編集可能な場合のみドロップエリアを表示
        if (!this.readOnly) {
            const drop = document.createElement("div");
            drop.className = "attachment-drop-zone";
            drop.textContent = "写真・図面・PDFをここにドロップ";

            this.setDragAndDrop(drop, group.attachmentGroupId);
            body.append(drop);
        }

        // 添付ファイル一覧
        const grid = document.createElement("div");
        grid.className = "attachment-grid";

        group.files.forEach((file, index) =>
            grid.append(this.renderFile(group, file, index))
        );

        body.append(grid);
        section.append(body);

        return section;
    }

    renderFile(group, file, index) {
        const card = document.createElement("article");
        card.className = "attachment-card";

        const preview = document.createElement("button");
        preview.type = "button";
        preview.className = "attachment-preview";

        if (file.fileType === "IMAGE") {
            const img = document.createElement("img");
            img.loading = "lazy";
            img.alt = file.displayName;
            img.src = this.contentUrl(file.attachmentId);
            preview.append(img);
            preview.onclick = () => this.openViewer(group, index);
        } else {
            const badge = document.createElement("span");
            badge.className = "attachment-pdf";
            badge.textContent = "PDF";
            preview.append(badge);
            preview.onclick = () => window.open(
                this.contentUrl(file.attachmentId), "_blank", "noopener"
            );
        }

        const name = document.createElement("span");
        name.className = "attachment-name";
        name.title = file.displayName;
        name.textContent = file.displayName;

        const menu = document.createElement("div");
        menu.className = "attachment-file-actions";

        if (!this.readOnly && !this.assigned) {
            menu.append(this.button("変更", () => this.renameFile(file)));
        }

        menu.append(this.button("保存", () => {
            location.href = this.contentUrl(file.attachmentId, true);
        }));

        if (!this.readOnly && (!this.assigned ||
            this.deletableFileIds.has(Number(file.attachmentId)))) {

            menu.append(this.button("削除", () => this.deleteFile(file)));
        }

        card.append(preview, name, menu);
        return card;
    }

    button(label, handler) {
        const b = document.createElement("button");
        b.type = "button";
        b.className = "attachment-small-btn";
        b.textContent = label;

        if (["ファイル追加", "📷 撮影", "名前変更", "変更", "削除"].includes(label)) {
            b.dataset.attachmentOperation = "true";
            // 事務側の操作は従来のスマホ制限を維持する
            if (!this.assigned) b.dataset.mobileWrite = "true";
            b.disabled = this.readOnly || this.busy;
        }
        b.addEventListener("click", handler);
        return b;
    }

    chooseFiles(id) {
        if (this.readOnly || this.busy || !this.fileInput) return;

        this.activeGroupId = id;
        this.fileInput.value = "";
        this.fileInput.click();
    }

    takePhoto(id) {
        if (this.readOnly || this.busy || !this.cameraInput) return;

        this.activeGroupId = id;
        this.cameraInput.value = "";
        this.cameraInput.click();
    }

    setDragAndDrop(drop, groupId) {
        drop.addEventListener("dragover", e => { e.preventDefault(); drop.classList.add("is-dragover"); });
        drop.addEventListener("dragleave", () => drop.classList.remove("is-dragover"));
        drop.addEventListener("drop", e => {
            e.preventDefault();
            drop.classList.remove("is-dragover");
            this.handleFiles(e.dataTransfer.files, groupId);
        });
    }

    async handleFiles(fileList, groupId = this.activeGroupId) {
        const files = Array.from(fileList ?? []);

        if (!groupId || !files.length || this.readOnly || this.busy) return;

        if (this.fileInput) this.fileInput.value = "";
        if (this.cameraInput) this.cameraInput.value = "";

        await this.withWrite(async scope => {
            for (const file of files) {
                if (!this.isCurrent(scope)) return;

                if (!this.assigned) {
                    await AttachmentRepository.upload(
                        this.parentType, scope.parentId, groupId, [file]
                    );
                    continue;
                }

                // 同じ登録操作内の再送では同じUUIDを使用する
                const requestId = crypto.randomUUID();

                while (this.isCurrent(scope)) {
                    try {
                        await AttachmentRepository.assignedUpload(
                            scope.parentId, scope.assignmentId,
                            groupId, file, requestId
                        );
                        break;
                    } catch (error) {
                        if (!this.isCurrent(scope)) return;

                        const retry = await DialogService.confirm(
                            `${file.name} の保存に失敗しました。\n再試行しますか？\n${error.message}`
                        );

                        if (!retry) throw error;
                    }
                }
            }
        });
    }

    async createGroup() {
        await this.withWrite(async scope => {
            const name = await DialogService.prompt("フォルダ名を入力してください");

            if (!name?.trim() || !this.isCurrent(scope)) return;

            if (this.assigned) {
                await AttachmentRepository.assignedCreateGroup(
                    scope.parentId, scope.assignmentId, name.trim()
                );
            } else {
                await AttachmentRepository.createGroup(
                    this.parentType, scope.parentId, name.trim()
                );
            }
        });
    }

    async deleteFile(file) {
        if (this.assigned &&
            !this.deletableFileIds.has(Number(file.attachmentId))) return;

        await this.withWrite(async scope => {
            if (!await DialogService.confirm(
                `「${file.displayName}」を削除しますか？`)) return;

            if (!this.isCurrent(scope)) return;

            if (this.assigned) {
                await AttachmentRepository.assignedDeleteFile(
                    scope.parentId, scope.assignmentId, file.attachmentId
                );
            } else {
                await AttachmentRepository.deleteFile(file.attachmentId);
            }
        });
    }

    async renameGroup(group) { const name = await DialogService.prompt("新しいフォルダ名", group.groupName); if (!name?.trim() || name.trim() === group.groupName) return; try { await AttachmentRepository.renameGroup(group.attachmentGroupId, name.trim()); await this.refresh(); } catch (e) { DialogService.error(e.message); } }
    async deleteGroup(group) { if (!await DialogService.confirm(`「${group.groupName}」と中のファイルを削除しますか？`)) return; try { await AttachmentRepository.deleteGroup(group.attachmentGroupId); await this.refresh(); } catch (e) { DialogService.error(e.message); } }
    async renameFile(file) { const name = await DialogService.prompt("新しいファイル名", file.displayName); if (!name?.trim() || name.trim() === file.displayName) return; try { await AttachmentRepository.renameFile(file.attachmentId, name.trim()); await this.refresh(); } catch (e) { DialogService.error(e.message); } }
    openViewer(group, startIndex) {
        const images = group.files.filter(f => f.fileType === "IMAGE"); const selected = group.files[startIndex]; let index = Math.max(0, images.findIndex(f => f.attachmentId === selected.attachmentId));
        const overlay = document.createElement("div"); overlay.className = "attachment-viewer"; overlay.tabIndex = 0;
        this.viewer?.remove();
        this.viewer = overlay;
        const img = document.createElement("img"); const caption = document.createElement("div"); caption.className = "attachment-viewer-caption";
        const show = () => {
            const file = images[index];
            img.src = this.contentUrl(file.attachmentId);
            img.alt = file.displayName;
            caption.textContent = `${file.displayName}　${index + 1} / ${images.length}`;
        };
        const close = () => {
            overlay.remove();
            if (this.viewer === overlay) this.viewer = null;
        };
        const move = delta => { index = (index + delta + images.length) % images.length; show(); };
        overlay.append(this.button("×", close), this.button("‹", () => move(-1)), img, this.button("›", () => move(1)), caption);
        overlay.querySelectorAll("button")[0].className = "attachment-viewer-close"; overlay.querySelectorAll("button")[1].className = "attachment-viewer-prev"; overlay.querySelectorAll("button")[2].className = "attachment-viewer-next";
        overlay.addEventListener("keydown", e => { if (e.key === "Escape") close(); if (e.key === "ArrowLeft") move(-1); if (e.key === "ArrowRight") move(1); });
        overlay.addEventListener("click", e => { if (e.target === overlay) close(); }); document.body.append(overlay); show(); overlay.focus();
    }

    // 操作権限に応じてボタンや入力欄を制御する
    updateControls() {
        const disabled = !this.parentId || this.readOnly || this.busy;

        this.toolbar?.classList.toggle("none", this.readOnly);

        if (this.fileInput) this.fileInput.disabled = disabled;
        if (this.cameraInput) this.cameraInput.disabled = disabled;
        if (this.createButton) this.createButton.disabled = disabled;

        this.root.querySelectorAll("[data-attachment-operation]")
            .forEach(el => { el.disabled = disabled; });
    }

    // 操作中に別の伝票へ切り替わっていないか確認する
    isCurrent(scope) {
        return scope.version === this.contextVersion && this.root.isConnected;
    }

    // 書き込み処理の二重実行・伝票の取り違えを防止する
    async withWrite(action) {
        if (!this.parentId || this.readOnly || this.busy) return;

        const scope = {
            parentId: this.parentId,
            assignmentId: this.assignmentId,
            version: this.contextVersion
        };

        this.busy = true;
        this.updateControls();

        try {
            await action(scope);
        } catch (error) {
            if (this.isCurrent(scope)) {
                DialogService.error(error.message);
            }
        } finally {
            if (this.isCurrent(scope)) {
                try {
                    await this.refresh();
                } catch (error) {
                    if (this.isCurrent(scope)) DialogService.error(error.message);
                } finally {
                    if (this.isCurrent(scope)) {
                        this.busy = false;
                        this.updateControls();
                    }
                }
            }
        }
    }
}
