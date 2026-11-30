package com.mash.kiosk;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.EditText;
import android.widget.LinearLayout;

/** L2 chat page (page 8): AI contact with live house context.
 *  Extracted verbatim from DashboardView in the 2026-11-30 refactor: the panel
 *  owns its state, paints and flows; the view keeps the shared chrome (data
 *  feeds, common paints, SettingsCallback, buildL2Live snapshot). */
final class L2Panel {
    private final DashboardView ui;

    L2Panel(DashboardView ui) {
        this.ui = ui;
        initPaints();
        restoreSettings();
    }

    // ---- state (identifiers unchanged from the DashboardView era) ----
    static final int L2_MAX_MSGS = 40;
    // {role, text, wrapped-lines cache}: lines are computed ONCE per message,
    // not on every frame (the wrap loop was the hot path of onDraw).
    final java.util.ArrayList<Object[]> l2Messages = new java.util.ArrayList<>();
    // Reusable L2 paints (no per-frame allocations).
    final Paint l2UserFill = new Paint();
    final Paint l2UserBorder = new Paint();
    final Paint l2AssistantFill = new Paint();
    final Paint l2AssistantBorder = new Paint();
    final Paint l2ErrorFill = new Paint();
    final Paint l2ErrorBorder = new Paint();
    private final Paint l2ChipFill = new Paint();
    private final Paint l2ChipBorder = new Paint();
    private final Paint l2ChipBorderDim = new Paint();
    final Paint l2ModelFill = new Paint();
    final Paint l2ModelBorder = new Paint();
    final Paint l2ModelBorderActive = new Paint();
    private final Paint l2InputFill = new Paint();
    private final Paint l2InputBorder = new Paint();
    final Paint l2InputBorderDim = new Paint();
    volatile boolean l2Busy = false;
    volatile boolean l2KeyReady = false;
    volatile String l2Model = "mistral-small-2603";
    volatile double l2Eur = -1.0;            // <0 = unknown yet
    volatile int l2Requests = -1;
    volatile long l2StatusStamp = 0;
    final android.graphics.RectF[] l2ChipRects = new android.graphics.RectF[4];
    final android.graphics.RectF l2InputRect = new android.graphics.RectF();
    final String[] l2ChipTexts = {"Стан дому", "Проблеми?", "Порада", "Коротко"};
    volatile String l2ModelPick = "auto";      // "auto" or "provider/model"
    volatile String l2CatalogJson = null;     // cached /api/l2/models body
    volatile boolean l2SafeOnly = true;        // only no-training models (privacy rule)
    float lastTouchX = -1;
    float lastTouchY = -1;
    final android.graphics.RectF l2ModelRect = new android.graphics.RectF();
    private void initPaints() {
      l2UserFill.setColor(Color.parseColor("#1A1512"));
      l2UserBorder.setColor(Color.parseColor("#FF6A00"));
      l2UserBorder.setStyle(Paint.Style.STROKE);
      l2UserBorder.setStrokeWidth(3f);
      l2AssistantFill.setColor(Color.parseColor("#10151D"));
      l2AssistantBorder.setColor(Color.parseColor("#2E3A4E"));
      l2AssistantBorder.setStyle(Paint.Style.STROKE);
      l2AssistantBorder.setStrokeWidth(3f);
      l2ErrorFill.setColor(Color.parseColor("#1F1214"));
      l2ErrorBorder.setColor(Color.parseColor("#F07178"));
      l2ErrorBorder.setStyle(Paint.Style.STROKE);
      l2ErrorBorder.setStrokeWidth(3f);
      l2ChipFill.setColor(Color.parseColor("#131A24"));
      l2ChipBorder.setColor(Color.parseColor("#2E3A4E"));
      l2ChipBorder.setStyle(Paint.Style.STROKE);
      l2ChipBorder.setStrokeWidth(3f);
      l2ChipBorderDim.setColor(Color.parseColor("#2A3140"));
      l2ChipBorderDim.setStyle(Paint.Style.STROKE);
      l2ChipBorderDim.setStrokeWidth(3f);
      l2ModelFill.setColor(Color.parseColor("#0F141D"));
      l2ModelBorder.setColor(Color.parseColor("#2E3A4E"));
      l2ModelBorder.setStyle(Paint.Style.STROKE);
      l2ModelBorder.setStrokeWidth(3f);
      l2ModelBorderActive.setColor(Color.parseColor("#3D5A80"));
      l2ModelBorderActive.setStyle(Paint.Style.STROKE);
      l2ModelBorderActive.setStrokeWidth(3f);
      l2InputFill.setColor(Color.parseColor("#0D1219"));
      l2InputBorder.setColor(Color.parseColor("#FF6A00"));
      l2InputBorder.setStyle(Paint.Style.STROKE);
      l2InputBorder.setStrokeWidth(3f);
      l2InputBorderDim.setColor(Color.parseColor("#4C5566"));
      l2InputBorderDim.setStyle(Paint.Style.STROKE);
      l2InputBorderDim.setStrokeWidth(3f);    }

    private void restoreSettings() {
        if (ui.callback != null) {
            String savedModel = ui.callback.getL2Setting("l2_model");
            if (savedModel != null && savedModel.length() > 0) l2ModelPick = savedModel;
            String savedSafe = ui.callback.getL2Setting("l2_safe_only");
            if (savedSafe != null && savedSafe.length() > 0) l2SafeOnly = "1".equals(savedSafe);
        }
    }

    /** Page-7 touch dispatch; true when the tap was consumed. */
    boolean handleTap(int x, int y) {
        for (int i = 0; i < l2ChipRects.length; i++) {
            if (l2ChipRects[i] != null && l2ChipRects[i].contains(x, y)) {
                sendL2(l2ChipTexts[i]);
                return true;
            }
        }
        if (l2ModelRect != null && l2ModelRect.contains(x, y)) {
            showL2ModelDialog();
            return true;
        }
        if (l2InputRect != null && l2InputRect.contains(x, y)) {
            showL2InputDialog();
            return true;
        }
        return false;
    }

        void draw(Canvas canvas, int w, int h, int topPad) {
            int side = ui.dp(12);
            int contentW = w - side * 2 - ui.dp(112); // page buttons on the right edge

            ui.label.setColor(Color.parseColor("#8A93A6"));
            canvas.drawText("L2 \u00b7 AI-КОНТАКТ ДОМУ", side, topPad - ui.dp(12), ui.label);

            // Status line: model + shared spend ledger, or agent-not-reachable.
            long now = android.os.SystemClock.elapsedRealtime();
            boolean statusFresh = l2StatusStamp > 0 && (now - l2StatusStamp) < 300000;
            String status;
            int statusColor;
            if (statusFresh && l2KeyReady) {
                status = l2Model + " \u00b7 ~" + String.format("%.4f", l2Eur < 0 ? 0 : l2Eur)
                        + " \u20ac \u00b7 запитів: " + (l2Requests < 0 ? 0 : l2Requests);
                statusColor = Color.parseColor("#45D483");
            } else if (statusFresh) {
                status = "агент ноута відповів, але ключ Mistral не знайдено";
                statusColor = Color.parseColor("#F07178");
            } else {
                status = "статус L2 невідомий (чекую агент ноута…)";
                statusColor = Color.parseColor("#F4BD52");
            }
            if (l2Busy) {
                status += "  \u00b7 L2 дума\u0454\u2026";
                statusColor = Color.parseColor("#F4BD52");
            }
            ui.small.setColor(statusColor);
            canvas.drawText(status, side, topPad + ui.dp(12), ui.small);

            // Input button pinned to the bottom.
            int inputH = ui.dp(52);
            int inputY = h - ui.dp(16) - inputH;
            l2InputRect.set(side, inputY, side + contentW, inputY + inputH);
            canvas.drawRoundRect(l2InputRect, ui.dp(14), ui.dp(14), l2InputFill);
            canvas.drawRoundRect(l2InputRect, ui.dp(14), ui.dp(14), l2Busy ? l2InputBorderDim : l2InputBorder);
            ui.small.setColor(Color.parseColor(l2Busy ? "#4C5566" : "#E6EAF2"));
            String inputLabel = l2Busy ? "L2 відповіда\u0454, зачекай…" : "\uff0b НОВЕ ПИТАННЯ (клавіатура)";
            canvas.drawText(inputLabel, side + ui.dp(18), inputY + inputH / 2 + ui.dp(6), ui.small);

            // Quick-question chips above the input.
            int chipsH = ui.dp(44);
            int chipsY = inputY - ui.dp(10) - chipsH;
            // Model picker bar above the chips: "МОДЕЛЬ: <short> ▾".
            int modelH = ui.dp(38);
            int modelY = chipsY - ui.dp(8) - modelH;
            l2ModelRect.set(side, modelY, side + contentW, modelY + modelH);
            canvas.drawRoundRect(l2ModelRect, ui.dp(10), ui.dp(10), l2ModelFill);
            canvas.drawRoundRect(l2ModelRect, ui.dp(10), ui.dp(10), l2ModelPick.equals("auto") ? l2ModelBorder : l2ModelBorderActive);
            String modelLabel = l2ModelPick.equals("auto")
                    ? "МОДЕЛЬ: авто \u00b7 " + l2Model
                    : "МОДЕЛЬ: " + l2ModelPick;
            if (modelLabel.length() > 46) {
                modelLabel = modelLabel.substring(0, 45) + "\u2026";
            }
            ui.small.setColor(Color.parseColor("#C9D2E0"));
            canvas.drawText(modelLabel + "  \u25be", side + ui.dp(16), modelY + modelH / 2 + ui.dp(6), ui.small);
            int chipGap = ui.dp(10);
            int chipW = (contentW - chipGap * (l2ChipTexts.length - 1)) / l2ChipTexts.length;
            for (int i = 0; i < l2ChipTexts.length; i++) {
                int cx = side + i * (chipW + chipGap);
                if (l2ChipRects[i] == null) {
                    l2ChipRects[i] = new android.graphics.RectF();
                }
                l2ChipRects[i].set(cx, chipsY, cx + chipW, chipsY + chipsH);
                canvas.drawRoundRect(l2ChipRects[i], ui.dp(12), ui.dp(12), l2ChipFill);
                canvas.drawRoundRect(l2ChipRects[i], ui.dp(12), ui.dp(12), l2Busy ? l2ChipBorderDim : l2ChipBorder);
                ui.small.setColor(Color.parseColor(l2Busy ? "#4C5566" : "#C9D2E0"));
                String chipText = l2ChipTexts[i];
                float tw = ui.small.measureText(chipText);
                canvas.drawText(chipText, cx + (chipW - tw) / 2, chipsY + chipsH / 2 + ui.dp(6), ui.small);
            }

            // Message list fills the remaining area; older messages scroll out.
            int listTop = topPad + ui.dp(26);
            int listBottom = modelY - ui.dp(12);
            float lineH = ui.small.getTextSize() * 1.38f;
            int maxW = contentW - ui.dp(36);

            java.util.ArrayList<Object[]> visible = new java.util.ArrayList<>();
            java.util.ArrayList<java.util.ArrayList<String>> visibleLines = new java.util.ArrayList<>();
            float used = 0;
            synchronized (l2Messages) {
                for (int i = l2Messages.size() - 1; i >= 0; i--) {
                    Object[] m = l2Messages.get(i);
                    // Lines are wrapped ONCE per message and cached on the entry;
                    // re-wrapping every frame was the hot path of onDraw.
                    java.util.ArrayList<String> lines = (java.util.ArrayList<String>) m[2];
                    if (lines == null) {
                        lines = l2Wrap((String) m[1], ui.small, maxW);
                        float fullH = lines.size() * lineH + ui.dp(18);
                        if (fullH > listBottom - listTop) {
                            // One huge answer: keep its tail (newest part) that fits.
                            int keepLines = (int) ((listBottom - listTop - ui.dp(18)) / lineH);
                            if (keepLines < 1) {
                                keepLines = 1;
                            }
                            if (keepLines < lines.size()) {
                                lines = new java.util.ArrayList<>(lines.subList(lines.size() - keepLines, lines.size()));
                            }
                        }
                        m[2] = lines;
                    }
                    float bubbleH = lines.size() * lineH + ui.dp(18);
                    if (used + bubbleH > listBottom - listTop && !visible.isEmpty()) {
                        break;
                    }
                    visible.add(0, m);
                    visibleLines.add(0, lines);
                    used += bubbleH + ui.dp(8);
                }
            }

            if (visible.isEmpty()) {
                ui.small.setColor(Color.parseColor("#4C5566"));
                canvas.drawText("Нема\u0454 повідомлень \u2014 тапни чип питання нижче або напиши сво\u0454.",
                        side + ui.dp(8), listTop + ui.dp(30), ui.small);
                return;
            }

            float y = listTop;
            for (int i = 0; i < visible.size(); i++) {
                Object[] m = visible.get(i);
                java.util.ArrayList<String> lines = visibleLines.get(i);
                float bubbleH = lines.size() * lineH + ui.dp(18);
                boolean user = "user".equals(m[0]);
                boolean error = "error".equals(m[0]);
                float bubbleW = Math.min(maxW, contentW * 0.82f);
                android.graphics.RectF rect = new android.graphics.RectF();
                if (user) {
                    rect.set(side + contentW - bubbleW, y, side + contentW, y + bubbleH);
                } else {
                    rect.set(side, y, side + bubbleW, y + bubbleH);
                }
                canvas.drawRoundRect(rect, ui.dp(12), ui.dp(12),
                        user ? l2UserFill : (error ? l2ErrorFill : l2AssistantFill));
                canvas.drawRoundRect(rect, ui.dp(12), ui.dp(12),
                        user ? l2UserBorder : (error ? l2ErrorBorder : l2AssistantBorder));
                ui.small.setColor(Color.parseColor(error ? "#F07178" : "#E6EAF2"));
                float ty = y + ui.dp(14);
                for (String line : lines) {
                    canvas.drawText(line, rect.left + ui.dp(14), ty, ui.small);
                    ty += lineH;
                }
                y += bubbleH + ui.dp(8);
            }
        }

        /** Word-wrap for chat bubbles; preserves explicit newlines. */
        java.util.ArrayList<String> l2Wrap(String text, Paint paint, int maxWidth) {
            java.util.ArrayList<String> out = new java.util.ArrayList<>();
            if (text == null || text.length() == 0) {
                out.add("");
                return out;
            }
            String[] paragraphs = text.split("\n");
            for (String para : paragraphs) {
                String[] words = para.split(" ");
                String line = "";
                for (String word : words) {
                    String probe = line.length() == 0 ? word : line + " " + word;
                    if (paint.measureText(probe) <= maxWidth || line.length() == 0) {
                        line = probe;
                    } else {
                        out.add(line);
                        line = word;
                    }
                }
                out.add(line);
            }
            return out;
        }

        void addL2Message(String role, String text) {
            synchronized (l2Messages) {
                l2Messages.add(new Object[]{role, text, null});
                while (l2Messages.size() > L2_MAX_MSGS) {
                    l2Messages.remove(0);
                }
            }
        }

        void sendL2(String text) {
            if (l2Busy) {
                return;
            }
            String trimmed = text == null ? "" : text.trim();
            if (trimmed.length() == 0) {
                return;
            }
            addL2Message("user", trimmed);
            if (ui.callback == null) {
                addL2Message("error", "L2: колбек недоступний");
                ui.postInvalidate();
                return;
            }
            l2Busy = true;
            ui.postInvalidate();
            ui.callback.onL2(1, l2BuildRequest());
        }

        void requestStatus() {
            if (ui.callback != null) {
                ui.callback.onL2(0, null);
            }
        }

        String l2BuildRequest() {
            try {
                org.json.JSONArray history = new org.json.JSONArray();
                synchronized (l2Messages) {
                    int from = Math.max(0, l2Messages.size() - 20);
                    for (int i = from; i < l2Messages.size(); i++) {
                        Object[] m = l2Messages.get(i);
                        if (!"user".equals(m[0]) && !"assistant".equals(m[0])) {
                            continue;
                        }
                        org.json.JSONObject entry = new org.json.JSONObject();
                        entry.put("role", m[0]);
                        entry.put("content", m[1]);
                        history.put(entry);
                    }
                }
                org.json.JSONObject request = new org.json.JSONObject();
                request.put("history", history);
                request.put("live", ui.buildL2Live());
                request.put("model", l2ModelPick);
                return request.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        void requestL2Models() {
            if (ui.callback != null) {
                ui.callback.onL2(3, null);
            }
        }

        /** Catalog answer from the agent (kind 3). */
        public void onL2Models(String body) {
            if (body != null && body.contains("\"providers\"")) {
                l2CatalogJson = body;
            }
            ui.postInvalidate();
        }

        void applyL2Model(String model) {
            l2ModelPick = model == null || model.length() == 0 ? "auto" : model;
            if (ui.callback != null) {
                ui.callback.onL2Setting("l2_model", l2ModelPick);
            }
            ui.postInvalidate();
        }

        void showL2ModelDialog() {
            final Context context = ui.callback != null ? ui.callback.getContext() : null;
            if (context == null) {
                return;
            }
            if (l2CatalogJson == null) {
                requestL2Models();
                return;
            }
            final java.util.ArrayList<String> values = new java.util.ArrayList<>();
            final java.util.ArrayList<String> labels = new java.util.ArrayList<>();
            // Row 0: the privacy filter toggle (user rule: no-training models only).
            int safeCount = 0;
            int totalCount = 0;
            try {
                org.json.JSONObject root = new org.json.JSONObject(l2CatalogJson);
                org.json.JSONArray providers = root.optJSONArray("providers");
                if (providers != null) {
                    for (int p = 0; p < providers.length(); p++) {
                        org.json.JSONObject provider = providers.optJSONObject(p);
                        if (provider == null) continue;
                        org.json.JSONArray safe = provider.optJSONArray("safe_models");
                        if (safe != null) safeCount += safe.length();
                        org.json.JSONArray all = provider.optJSONArray("models");
                        if (all != null) totalCount += all.length();
                    }
                }
            } catch (Exception ignored) {
            }
            values.add("__toggle_safe__");
            labels.add(l2SafeOnly
                    ? "Ф\u0406ЛЬТР \u00b7 лише безпечні (не навчають) \u2014 УВ\u0404МКН (моделей: " + safeCount + ") \u2014 тап: вимкнути"
                    : "Ф\u0406ЛЬТР \u00b7 лише безпечні \u2014 ВИМК (усі " + totalCount + ") \u2014 тап: увімкнути");
            values.add("auto");
            labels.add("АВТО \u00b7 " + l2Model + " (за замовчуванням)");
            try {
                org.json.JSONObject root = new org.json.JSONObject(l2CatalogJson);
                org.json.JSONArray providers = root.optJSONArray("providers");
                if (providers != null) {
                    for (int p = 0; p < providers.length(); p++) {
                        org.json.JSONObject provider = providers.optJSONObject(p);
                        if (provider == null) continue;
                        String providerId = provider.optString("id", "?");
                        String providerName = provider.optString("name", providerId);
                        org.json.JSONArray list = l2SafeOnly
                                ? provider.optJSONArray("safe_models")
                                : provider.optJSONArray("models");
                        if (list == null) continue;
                        for (int m = 0; m < list.length(); m++) {
                            String model = list.optString(m, null);
                            if (model == null || model.length() == 0) continue;
                            values.add(providerId + "/" + model);
                            labels.add(providerName + " \u00b7 " + model);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            final String[] labelArray = labels.toArray(new String[labels.size()]);
            new AlertDialog.Builder(context)
                    .setTitle("L2 \u00b7 модель (голос L2)")
                    .setItems(labelArray, new android.content.DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(android.content.DialogInterface dialog, int which) {
                            if (which < 0 || which >= values.size()) {
                                return;
                            }
                            String value = values.get(which);
                            if ("__toggle_safe__".equals(value)) {
                                l2SafeOnly = !l2SafeOnly;
                                if (ui.callback != null) {
                                    ui.callback.onL2Setting("l2_safe_only", l2SafeOnly ? "1" : "0");
                                }
                                dialog.dismiss();
                                showL2ModelDialog();
                                return;
                            }
                            applyL2Model(value);
                        }
                    })
                    .setNegativeButton("Скасувати", null)
                    .show();
        }

        void onReply(int kind, String body) {
            if (kind == 3) {
                onL2Models(body);
                return;
            }
            if (body == null) {
                body = "";
            }
            try {
                org.json.JSONObject reply = new org.json.JSONObject(body);
                if (kind == 0) {
                    l2KeyReady = reply.optBoolean("key_ready", false);
                    l2Model = reply.optString("model", l2Model);
                    if (reply.has("estimated_eur")) {
                        l2Eur = reply.optDouble("estimated_eur", -1.0);
                    }
                    if (reply.has("requests")) {
                        l2Requests = reply.optInt("requests", -1);
                    }
                    l2StatusStamp = android.os.SystemClock.elapsedRealtime();
                } else {
                    l2Busy = false;
                    if (reply.optBoolean("ok", false)) {
                        String text = reply.optString("reply", "");
                        if (text.length() > 0) {
                            addL2Message("assistant", text);
                        }
                        if (reply.has("estimated_eur")) {
                            l2Eur = reply.optDouble("estimated_eur", l2Eur);
                            l2Requests = reply.optInt("requests", l2Requests);
                            l2StatusStamp = android.os.SystemClock.elapsedRealtime();
                        }
                    } else {
                        addL2Message("error", "L2: " + l2DescribeError(reply.optString("error", "?")));
                    }
                }
            } catch (Exception e) {
                if (kind == 1) {
                    l2Busy = false;
                    addL2Message("error", "L2: агент відповів не-JSON");
                }
            }
            ui.postInvalidate();
        }

        String l2DescribeError(String error) {
            if ("key_missing".equals(error)) return "ключ Mistral не знайдено на ноуті";
            if ("mistral_401".equals(error)) return "ключ Mistral відхилено";
            if ("mistral_429".equals(error)) return "ліміт запитів Mistral, спробуй пізніше";
            if ("network".equals(error)) return "не дістатися до агента ноута";
            if (error != null && error.startsWith("http_")) return "агент ноута відповів " + error.substring(5);
            if (error != null && error.startsWith("mistral_")) return "Mistral відповів " + error.substring(8);
            return error;
        }

        void showL2InputDialog() {
            final Context context = ui.callback != null ? ui.callback.getContext() : null;
            if (context == null || l2Busy) {
                return;
            }
            LinearLayout box = new LinearLayout(context);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding((int) ui.dip(20), (int) ui.dip(12), (int) ui.dip(20), (int) ui.dip(6));
            final EditText input = new EditText(context);
            input.setHint("Питання до L2…");
            input.setSingleLine(false);
            input.setMaxLines(4);
            box.addView(input);
            new AlertDialog.Builder(context)
                    .setTitle("L2 \u00b7 нове питання")
                    .setView(box)
                    .setPositiveButton("Надіслати", new android.content.DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(android.content.DialogInterface dialog, int which) {
                            String text = input.getText().toString().trim();
                            if (text.length() > 0) {
                                sendL2(text);
                            }
                        }
                    })
                    .setNegativeButton("Скасувати", null)
                    .show();
        }

    // ==================== Keyboard bridge (page 8) ====================

    /** Feature probe: keeps the status line honest about agent reachability. */
}
