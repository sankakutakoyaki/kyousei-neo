"use strict"

import { initCommon } from "../../../bootstrap/initPage.js";
import { initPageCache } from "../../../bootstrap/initPageCache.js";
import { createRecycleMakerColumns, createRecycleManufacturerColumns, createRecyclePriceColumns } from "./columns.js";
import { registerController } from "../../../application/controllerRegistry.js";
import { filterFactory } from "../../../util/filterFactory.js";
import { RecycleMakerRepository } from "../../../repositories/corporation/recyclemaker/RecycleMakerRepository.js";
import { RecycleManufacturerRepository } from "../../../repositories/corporation/recyclemaker/RecycleManufacturerRepository.js";
import { RecyclePriceRepository } from "../../../repositories/corporation/recyclemaker/RecyclePriceRepository.js";
import { RecycleItemRepository } from "../../../repositories/corporation/recyclemaker/RecycleItemRepository.js";
import { getController } from "../../../application/controllerRegistry.js";
import { createMasterPage } from "../../../core/page/createMasterPage.js";

export async function init() {
    await initCommon();
    await initPageCache("/api/recyclemaker/init/cache");

    // tab1
    const maker = recycleMakerPage();
    registerController("recycleMaker", maker);
    maker.init();
    await maker.refresh();

    // tab2
    const manufacturer = recycleManufacturerPage();
    registerController("recycleManufacturer", manufacturer);
    manufacturer.init();
    await manufacturer.refresh();

    // tab3
    const price = await recyclePricePage();
    registerController("recyclePrice", price);
    price.init();
    await price.refresh();
}

export const recycleMakerPage = () =>
    createMasterPage({
        key: "recycleMaker",
        tableId: "table-01",
        footerId: "footer-01",
        formId: "form-01",
        idKey: "recycleMakerId",
        repository: RecycleMakerRepository,
        saveHandler: RecycleMakerRepository.save,
        columns: createRecycleMakerColumns(),
        submitText: "保存",
        cancelText: "キャンセル",
        components: {combo: true, input: true},
        afterSave: refreshMakerChildren,
        model: {
            pageSize: 50
        },
        validateBusiness: async (payload, currentEntity) => {
            const code =
                payload.code !== undefined
                    ? payload.code
                    : currentEntity?.code;

            if (code != null && Number(code) === 0) {
                throw {
                    message: "コードは0以外の数字を入力してください",
                    fields: ["code"]
                };
            }
        }
    });

export const recycleManufacturerPage = () =>
    createMasterPage({
        key: "recycleManufacturer",
        tableId: "table-02",
        footerId: "footer-02",
        formId: "form-02",
        idKey: "recycleManufacturerId",
        repository: RecycleManufacturerRepository,
        saveHandler: RecycleManufacturerRepository.save,
        columns: createRecycleManufacturerColumns(),
        submitText: "保存",
        cancelText: "キャンセル",
        components: {combo: true, input: true},
        model: {
            filters: {code: filterFactory.equals("code")},
            pageSize: 50
        },
        // validateBusiness: async (payload) => {
        //     if(!payload.recycleMakerId){
        //         throw {
        //             message: "略称を選択してください",
        //             fields: ["code"]
        //         };
        //     }
        // }
        validateBusiness: async (payload) => {
            const isInsert =
                !payload.recycleManufacturerId ||
                Number(payload.recycleManufacturerId) === 0;

            if (isInsert && (
                payload.recycleMakerId == null ||
                Number(payload.recycleMakerId) === 0
            )) {
                throw {
                    message: "略称を選択してください",
                    fields: ["code"]
                };
            }
        }
    });

export const recyclePricePage = async () => {
    const items = await RecycleItemRepository.search({
        state: APP.cache.common.state.INITIAL
    });

    let original = null;

    return createMasterPage({
        key: "recyclePrice",
        tableId: "table-03",
        footerId: "footer-03",
        formId: "form-03",
        idKey: "recycleMakerId",
        repository: RecyclePriceRepository,
        saveHandler: RecyclePriceRepository.save,
        columns: createRecyclePriceColumns(items),
        submitText: "保存",
        cancelText: "キャンセル",
        components: {combo: true, input: true},
        checkable: false,
        model: {
            filters: {code: filterFactory.equals("code")},
            pageSize: 50
        },
        onOpen: data => {
            original = structuredClone(data);
        },

        beforeSave: (payload, form) => {
            if (!original?.priceDetail) {
                throw new Error("料金詳細を取得できていません。開き直してください。");
            }

            payload.details = [];

            // 変更された品目だけを送信する
            for (const item of items) {
                const i = item.recycleItemId;

                const price = readRecycleAmount(form, `price${i}`);
                const taxIncludedPrice = readRecycleAmount(form, `tax-included-price${i}`);

                const oldPrice = original[`price${i}`] ?? null;
                const oldTaxPrice = original[`taxIncludedPrice${i}`] ?? null;

                if (price === oldPrice && taxIncludedPrice === oldTaxPrice) {
                    continue;
                }

                // 税込金額だけの登録は不可
                if (price == null && taxIncludedPrice != null) {
                    throw {
                        message: "税別金額を入力してください。",
                        fields: [`price${i}`]
                    };
                }

                if (taxIncludedPrice != null && taxIncludedPrice < price) {
                    throw {
                        message: "税込金額は税別金額以上で入力してください。",
                        fields: [`tax-included-price${i}`]
                    };
                }

                payload.details.push({
                    recyclePriceId: original[`recyclePriceId${i}`] ?? null,
                    recycleMakerId: original.recycleMakerId,
                    recycleItemId: i,
                    version: original[`priceVersion${i}`] ?? null,
                    price,
                    taxIncludedPrice
                });
            }

            if (payload.details.length === 0) {
                throw new Error("変更がありません。");
            }
        }
    });
};

async function refreshMakerChildren(){
    const keys = [
        "recycleManufacturer",
        "recyclePrice"
    ];
    for(const key of keys){
        const controller = getController(key);
        await controller?.refresh();
    }
}

// 金額取得（空欄はNULLとして扱う）
function readRecycleAmount(form, name) {
    const el = form.querySelector(`[name="${name}"]`);

    if (!el) {
        throw new Error(`料金入力欄が見つかりません：${name}`);
    }

    const value = el.value.replace(/,/g, "").trim();
    if (value === "") return null;

    const amount = Number(value);

    if (!Number.isSafeInteger(amount) || amount <= 0 || amount > 2147483647) {
        throw {
            message: "金額は正の整数で入力してください。",
            fields: [name]
        };
    }

    return amount;
}