# メニュー項目の編集

サイドバー・ハンバーガー・インデックス画面のアイコンメニューは、`src/main/resources/templates/fragments/common/menu.html` の同じ項目定義を使います。

| メニュー | 編集するFragment |
| --- | --- |
| 運行 | `operationsFragment` |
| 登録 | `registFragment` |
| 業務 | `businessFragment` |
| 管理 | `managementFragment` |
| 設定 | `settingFragment` |

各項目の `text` が表示名、`path` がリンク先、`icon` が画像、`target` が読み込み先です。項目を囲む `sec:authorize` が表示権限です。並び順はHTMLの記述順です。項目の追加・変更はここだけで行ってください。

各インデックスの `nav` で `menuCards=true` を指定すると、共通の `itemFragment` がアイコン用buttonを描画します。通常の呼び出しは従来のサイドバー用divです。画面全体の構成や見出しは各 `fragments/pages/index/*.html` に残しています。「ホーム」は従来どおりハンバーガー側のみ表示します。

CSSと画面遷移処理は既存のものを使用します。PCではサイドバー、スマホではハンバーガーと画面内アイコンという切り替えを維持しています。設定のアイコンも共通定義に合わせ、管理者だけに「権限管理」を表示します。
