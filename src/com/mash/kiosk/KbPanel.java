package com.mash.kiosk;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.EditText;
import android.widget.LinearLayout;

/** Keyboard bridge page (page 9 КЛАВ): live typing handoff tablet -> laptop.
 *  Extracted verbatim from DashboardView in the 2026-11-30 refactor; owns its
 *  state, paints and dialog; the view keeps the shared chrome. */
final class KbPanel {
    private final DashboardView ui;

    KbPanel(DashboardView ui) {
        this.ui = ui;
        initPaints();
    }

    // ---- state (identifiers unchanged from the DashboardView era) ----
    final android.graphics.RectF[] kbRects = new android.graphics.RectF[6];
    volatile boolean kbAvailable = false;
    volatile long kbStamp = 0;            // last successful /api/kb round-trip
    volatile boolean kbBusy = false;      // one sel/replace/clip op in flight
    volatile String kbResult = "";
    volatile long kbResultAt = 0;
    volatile String kbText = "";           // mirror of the laptop field draft
    String kbSentText = "";               // UI thread only: fragment already streamed

    // ---- panel paints (same palette as the L2 page, owned locally) ----
    private final Paint inputFill = new Paint();
    private final Paint inputBorder = new Paint();
    private final Paint chipFill = new Paint();
    private final Paint chipBorder = new Paint();
    private final Paint chipBorderDim = new Paint();

    private void initPaints() {
        chipFill.setColor(Color.parseColor("#131A24"));
        chipBorder.setColor(Color.parseColor("#2E3A4E"));
        chipBorder.setStyle(Paint.Style.STROKE);
        chipBorder.setStrokeWidth(3f);
        chipBorderDim.setColor(Color.parseColor("#2A3140"));
        chipBorderDim.setStyle(Paint.Style.STROKE);
        chipBorderDim.setStrokeWidth(3f);
        inputFill.setColor(Color.parseColor("#0D1219"));
        inputBorder.setColor(Color.parseColor("#FF6A00"));
        inputBorder.setStyle(Paint.Style.STROKE);
        inputBorder.setStrokeWidth(3f);
    }

    /** Page-8 touch dispatch; true when the tap was consumed. */
    boolean handleTap(int x, int y) {
        for (int i = 0; i < kbRects.length; i++) {
            if (kbRects[i] != null && kbRects[i].contains(x, y)) {
                kbTap(i);
                return true;
            }
        }
        return false;
    }

    void requestProbe() {
        if (ui.callback != null) {
            ui.callback.onKb(0, null);
        }
    }

    /** Rect indices: 0 take, 1 live type (primary), 2 replace, 3 enter, 4 backspace, 5 clip. */
    void kbTap(int i) {
        if (ui.callback == null) {
            return;
        }
        ui.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
        if (i == 1) {
            showKbTypeDialog();
            return;
        }
        if (i == 3) {
            ui.callback.onKb(3, kbKeyJson("enter", 1));
            ui.postInvalidate();
            return;
        }
        if (i == 4) {
            ui.callback.onKb(3, kbKeyJson("backspace", 1));
            ui.postInvalidate();
            return;
        }
        if (kbBusy) {
            return;
        }
        kbBusy = true;
        if (i == 0) {
            kbResult = "";
            ui.callback.onKb(1, null);                       // take the laptop field text
        } else if (i == 2) {
            if (kbText == null || kbText.length() == 0) {
                kbBusy = false;
                kbResult = "чернетка порожня — спершу візьми з ноута або набери";
                kbResultAt = android.os.SystemClock.elapsedRealtime();
                ui.postInvalidate();
                return;
            }
            ui.callback.onKb(4, kbJson("text", kbText));      // wholesale draft replace
        } else if (i == 5) {
            if (kbText == null || kbText.length() == 0) {
                kbBusy = false;
                kbResult = "чернетка порожня";
                kbResultAt = android.os.SystemClock.elapsedRealtime();
                ui.postInvalidate();
                return;
            }
            ui.callback.onKb(5, kbJson("text", kbText));     // into the laptop clipboard
        }
        ui.postInvalidate();
    }

    static String kbJson(String key, String value) {
        try {
            org.json.JSONObject j = new org.json.JSONObject();
            j.put(key, value);
            return j.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    static String kbKeyJson(String key, int count) {
        try {
            org.json.JSONObject j = new org.json.JSONObject();
            j.put("key", key);
            j.put("count", count);
            return j.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    /** Live typing: every keystroke diff streams to the laptop's focused field. */
    void showKbTypeDialog() {
        final Context context = ui.callback != null ? ui.callback.getContext() : null;
        if (context == null) {
            return;
        }
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) ui.dip(20), (int) ui.dip(12), (int) ui.dip(20), (int) ui.dip(6));
        final EditText input = new EditText(context);
        input.setHint("Друкуєш тут — летить у поле ноута…");
        input.setSingleLine(false);
        input.setMaxLines(6);
        input.setText(kbText == null ? "" : kbText);
        input.setSelection(input.getText().length());
        kbSentText = input.getText().toString();
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                kbStreamSend(s.toString());
            }
        });
        box.addView(input);
        new AlertDialog.Builder(context)
                .setTitle("КЛАВ · живий набір → НОУТ")
                .setView(box)
                .setPositiveButton("Готово", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        kbText = input.getText().toString();
                        ui.postInvalidate();
                    }
                })
                .setNegativeButton("Скасувати", null)
                .setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(android.content.DialogInterface dialog) {
                        kbText = input.getText().toString();
                        ui.postInvalidate();
                    }
                })
                .show();
    }

    /** Diff the draft against what the laptop already has; stream only the delta. */
    void kbStreamSend(String cur) {
        if (ui.callback == null || cur == null) {
            return;
        }
        String prev = kbSentText;
        if (cur.equals(prev)) {
            return;
        }
        try {
            if (cur.length() > prev.length() && cur.startsWith(prev)) {
                ui.callback.onKb(2, kbJson("text", cur.substring(prev.length())));
            } else if (cur.length() < prev.length() && prev.startsWith(cur)) {
                ui.callback.onKb(3, kbKeyJson("backspace", prev.length() - cur.length()));
            } else {
                ui.callback.onKb(4, kbJson("text", cur));
            }
        } catch (Exception ignored) {
        }
        kbSentText = cur;
    }

    /** Agent answer for one /api/kb op (delivered on the UI thread). */
    void onResult(int kind, String body) {
        boolean ok = false;
        String result = null;
        try {
            org.json.JSONObject j = body == null ? null : new org.json.JSONObject(body);
            ok = j != null && j.optBoolean("ok", false);
            if (kind == 0) {
                if (!ok || j.optInt("kb", 0) != 1) {
                    result = "агент ноута недосяжний або старий (без /api/kb)";
                }
            } else if (kind == 1) {
                if (ok) {
                    String text = j.optString("text", "");
                    kbText = text;
                    kbSentText = text;
                    result = "взято з ноута: " + text.length() + " симв.";
                } else {
                    result = "поле ноута порожнє (" + (j == null ? "нема відповіді" : j.optString("error", "?")) + ")";
                }
            } else if (kind == 2) {
                if (!ok) {
                    result = "надсилання не вдалося";
                }
            } else if (kind == 3) {
                if (!ok) {
                    result = "клавіша не пройшла";
                }
            } else if (kind == 4) {
                result = ok ? "текст замінено на ноуті" : "заміна не вдалася";
            } else if (kind == 5) {
                result = ok ? "у буфері ноута: " + (kbText == null ? 0 : kbText.length()) + " симв." : "буфер не встановлено";
            }
        } catch (Exception e) {
            if (kind == 1 || kind == 4 || kind == 5) {
                result = "агент відповів не-JSON";
            }
        }
        if (ok) {
            kbStamp = android.os.SystemClock.elapsedRealtime();
        }
        if (kind == 0) {
            kbAvailable = ok;
        } else {
            kbAvailable = kbAvailable || ok;
        }
        kbBusy = false;
        if (result != null) {
            kbResult = result;
            kbResultAt = android.os.SystemClock.elapsedRealtime();
        }
        ui.postInvalidate();
    }

    android.graphics.RectF kbRect(int i) {
        if (kbRects[i] == null) {
            kbRects[i] = new android.graphics.RectF();
        }
        return kbRects[i];
    }

    void draw(Canvas canvas, int w, int h, int topPad) {
        int side = ui.dp(12);
        int contentW = w - side * 2 - ui.dp(112); // page buttons on the right edge

        ui.label.setColor(Color.parseColor("#8A93A6"));
        canvas.drawText("КЛАВІАТУРА · НОУТ ⇄ ПЛАНШЕТ", side, topPad - ui.dp(12), ui.label);

        long now = android.os.SystemClock.elapsedRealtime();
        boolean fresh = kbStamp > 0 && (now - kbStamp) < 120000;
        String status;
        int statusColor;
        if (fresh) {
            status = "агент ноута на зв'язку · набране тут летить у фокусне поле ноута";
            statusColor = Color.parseColor("#45D483");
        } else {
            status = kbBusy ? "агент ноута відповідає…" : "агент ноута недосяжний — клікни у поле вводу на ноуті та спробуй ще";
            statusColor = kbBusy ? Color.parseColor("#F4BD52") : Color.parseColor("#F07178");
        }
        ui.small.setColor(statusColor);
        canvas.drawText(status, side, topPad + ui.dp(12), ui.small);

        if (kbResult != null && kbResult.length() > 0) {
            ui.small.setColor((now - kbResultAt) < 8000 ? Color.parseColor("#F4BD52") : Color.parseColor("#4C5566"));
            String r = kbResult;
            float maxW = contentW - ui.dp(16);
            if (ui.small.measureText(r) > maxW) {
                while (r.length() > 1 && ui.small.measureText("…" + r) > maxW) {
                    r = r.substring(1);
                }
                r = "…" + r;
            }
            canvas.drawText(r, side, topPad + ui.dp(34), ui.small);
        }

        // Primary input pinned to the bottom (same place as the L2 input).
        int inputH = ui.dp(52);
        int inputY = h - ui.dp(16) - inputH;
        kbRect(1).set(side, inputY, side + contentW, inputY + inputH);
        canvas.drawRoundRect(kbRects[1], ui.dp(14), ui.dp(14), inputFill);
        canvas.drawRoundRect(kbRects[1], ui.dp(14), ui.dp(14), inputBorder);
        ui.small.setColor(Color.parseColor("#E6EAF2"));
        canvas.drawText("⌨ ЖИВИЙ НАБІР — друкуєш тут, текст іде на ноут", side + ui.dp(18), inputY + inputH / 2 + ui.dp(6), ui.small);

        // Key row above the input: ENTER and BACKSPACE.
        int rowH = ui.dp(44);
        int rowGap = ui.dp(10);
        int halfW = (contentW - rowGap) / 2;
        int row2Y = inputY - rowGap - rowH;
        kbRect(3).set(side, row2Y, side + halfW, row2Y + rowH);
        kbRect(4).set(side + halfW + rowGap, row2Y, side + contentW, row2Y + rowH);
        drawKbBtn(canvas, kbRects[3], "⏎ ENTER", false);
        drawKbBtn(canvas, kbRects[4], "⌫ BACKSPACE", false);

        // Take-from-laptop and clipboard rows.
        int row1Y = row2Y - rowGap - rowH;
        kbRect(0).set(side, row1Y, side + halfW, row1Y + rowH);
        kbRect(5).set(side + halfW + rowGap, row1Y, side + contentW, row1Y + rowH);
        drawKbBtn(canvas, kbRects[0], "⇦ ВЗЯТИ З ПОЛЯ НОУТА", kbBusy);
        drawKbBtn(canvas, kbRects[5], "📋 В БУФЕР НОУТА", kbBusy);

        // Replace-all row.
        int row0Y = row1Y - rowGap - rowH;
        kbRect(2).set(side, row0Y, side + contentW, row0Y + rowH);
        drawKbBtn(canvas, kbRects[2], "⇨ ЗАМІНИТИ ВСЕ В ПОЛІ НОУТА ЧЕРНЕТКОЮ", kbBusy);

        // Draft preview fills the rest.
        int prevY = topPad + ui.dp(46);
        int prevH = row0Y - rowGap - prevY;
        ui.drawPanel(canvas, side, prevY, contentW, prevH);
        ui.label.setColor(Color.parseColor("#E8ECF4"));
        canvas.drawText("ЧЕРНЕТКА (те, що піде на ноут)", side + ui.dp(16), prevY + ui.dp(28), ui.label);
        String draft = kbText == null ? "" : kbText;
        if (draft.length() == 0) {
            ui.small.setColor(Color.parseColor("#4C5566"));
            canvas.drawText("порожньо — візьми текст з поля ноута кнопкою ⇦ або набери", side + ui.dp(16), prevY + ui.dp(56), ui.small);
            return;
        }
        float lineH = ui.small.getTextSize() * 1.38f;
        java.util.ArrayList<String> lines = ui.l2.l2Wrap(draft, ui.small, contentW - ui.dp(36));
        int maxLines = (int) ((prevH - ui.dp(44)) / lineH);
        if (maxLines < 1) {
            maxLines = 1;
        }
        int from = Math.max(0, lines.size() - maxLines);
        ui.small.setColor(Color.parseColor("#C7CEDC"));
        float y = prevY + ui.dp(44) + lineH - ui.dp(6);
        for (int i = from; i < lines.size(); i++) {
            canvas.drawText(lines.get(i), side + ui.dp(16), y, ui.small);
            y += lineH;
        }
    }

    void drawKbBtn(Canvas canvas, android.graphics.RectF rect, String text, boolean busy) {
        canvas.drawRoundRect(rect, ui.dp(12), ui.dp(12), chipFill);
        canvas.drawRoundRect(rect, ui.dp(12), ui.dp(12), busy ? chipBorderDim : chipBorder);
        ui.small.setColor(Color.parseColor(busy ? "#4C5566" : "#C9D2E0"));
        float tw = ui.small.measureText(text);
        canvas.drawText(text, rect.left + (rect.width() - tw) / 2, rect.top + rect.height() / 2 + ui.dp(6), ui.small);
    }

}
