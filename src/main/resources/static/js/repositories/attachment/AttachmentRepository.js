"use strict";
import { apiFetch } from "../../core/api/apiFetch.js";

const base = (parentType, parentId) => `/api/attachments/${encodeURIComponent(parentType)}/${parentId}`;
const assignedBase = (orderId, assignmentId) => `/api/my-orders/${orderId}/assignments/${assignmentId}/attachments`;

export const AttachmentRepository = {
    async groups(parentType, parentId, assignmentId = null) {
        const query = new URLSearchParams();
        if (assignmentId != null) {
            query.set("assignmentId", assignmentId);
        }
        const url = `${base(parentType, parentId)}/groups`;
        const suffix = query.size ? `?${query}` : "";
        return (await apiFetch(url + suffix, {method: "GET"})).data ?? [];
    },
    async createGroup(parentType, parentId, name) { 
        return apiFetch(`${base(parentType, parentId)}/groups`, { data: { name } }); 
    },
    async renameGroup(groupId, name) { 
        return apiFetch(`/api/attachments/groups/${groupId}`, { method: "PATCH", data: { name } }); 
    },
    async deleteGroup(groupId) { 
        return apiFetch(`/api/attachments/groups/${groupId}`, { method: "DELETE" });
    },
    async upload(parentType, parentId, groupId, files) {
        const data = new FormData();[...files].forEach(file => data.append("files", file));
        return apiFetch(`${base(parentType, parentId)}/groups/${groupId}/files`, { data, timeout: 120000 });
    },
    async renameFile(fileId, name) { 
        return apiFetch(`/api/attachments/files/${fileId}`, { method: "PATCH", data: { name } }); 
    },
    async deleteFile(fileId) { 
        return apiFetch(`/api/attachments/files/${fileId}`, { method: "DELETE" }); 
    },
    contentUrl(fileId, download = false, assignmentId = null) {
        const query = new URLSearchParams();
        if (download) {
            query.set("disposition", "attachment");
        }
        if (assignmentId != null) {
            query.set("assignmentId", assignmentId);
        }
        const suffix = query.size ? `?${query}` : "";
        return `/api/attachments/files/${fileId}/content${suffix}`;
    },
    // 担当伝票の操作権限
    async assignedPermissions(orderId, assignmentId) {
        return (await apiFetch(
            `${assignedBase(orderId, assignmentId)}/permissions`,
            {method: "GET"}
        )).data;
    },
    // 担当伝票のフォルダ作成
    async assignedCreateGroup(orderId, assignmentId, name) {
        return apiFetch(
            `${assignedBase(orderId, assignmentId)}/groups`,
            {data: {name}}
        );
    },
    // 担当伝票のファイル追加
    async assignedUpload(orderId, assignmentId, groupId, file, requestId) {
        const data = new FormData();

        data.append("file", file);
        data.append("requestId", requestId);

        return apiFetch(
            `${assignedBase(orderId, assignmentId)}/groups/${groupId}/files`,
            {data, timeout: 120000}
        );
    },
    // 担当伝票のファイル削除
    async assignedDeleteFile(orderId, assignmentId, fileId) {
        return apiFetch(
            `${assignedBase(orderId, assignmentId)}/files/${fileId}`,
            {method: "DELETE"}
        );
    }
};
