package me.champdev.weblock;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * NEXUS Gestor de Contraseñas y Sesiones Web Permanentes:
 * - Bóveda cifrada AES-256-GCM (AndroidKeyStore)
 * - Autocompletado inteligente en páginas web + HTTP Auth
 * - Generador seguro de contraseñas + PIN Maestro opcional
 * - Respaldo cifrado de cookies de sesión para no perder cuentas abiertas
 */
public class PasswordManagerActivity extends Home {

    private String searchQuery = "";
    private final Set<String> revealedIds = new HashSet<>();
    private LinearLayout listWrap;
    private boolean sessionUnlocked;

    @Override boolean tabs() { return false; }

    @Override boolean kindBadges() { return false; }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sessionUnlocked = !PasswordVault.hasMasterPin(this);
    }

    @Override
    void build() {
        col.removeAllViews();
        firstCard = null;

        // Top Header
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(10));

        if (!App.tv) {
            ImageView back = iconButton(R.drawable.ic_p_back, App.t(R.string.home_close), v -> finish());
            ((LinearLayout.LayoutParams) back.getLayoutParams()).rightMargin = dp(8);
            header.addView(back);
        }

        ImageView lockIc = new ImageView(this);
        lockIc.setImageResource(R.drawable.ic_p_lock);
        lockIc.setColorFilter(GREEN);
        lockIc.setContentDescription("Gestor de contraseñas");
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(26), dp(26));
        ilp.rightMargin = dp(10);
        header.addView(lockIc, ilp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.addView(text("🔑 Gestor de Contraseñas", sp(21, 18), TEXT, true));
        int pwCount = PasswordVault.count(this);
        int sessCount = PasswordVault.savedSessionDomainCount(this);
        titleCol.addView(text(
            "Bóveda cifrada AES-256 · " + pwCount + " clave(s) · " + sessCount + " sesión(es) web activas",
            11.5f, 0xFF86EFAC, false));
        header.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));
        col.addView(header);

        // Quick Actions Bar
        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams arlp = new LinearLayout.LayoutParams(-1, -2);
        arlp.bottomMargin = dp(10);

        TextView addBtn = chip(v -> openEntryDialog(null));
        addBtn.setText("+ Nueva Contraseña");
        addBtn.setTextColor(0xFF042F2E);
        addBtn.setBackground(roundedCard(GREEN, GREEN, dp(14)));
        focusable(addBtn, dp(14));
        actionRow.addView(addBtn);

        TextView genBtn = chip(v -> showGeneratorDialog());
        genBtn.setText("🎲 Generador");
        genBtn.setTextColor(TEXT);
        genBtn.setBackground(roundedCard(CARD_HI, BORDER, dp(14)));
        focusable(genBtn, dp(14));
        actionRow.addView(genBtn);

        TextView pinBtn = chip(v -> showPinConfigDialog());
        boolean hasPin = PasswordVault.hasMasterPin(this);
        pinBtn.setText(hasPin ? "🔐 PIN: ON" : "🔓 Sin PIN");
        pinBtn.setTextColor(hasPin ? GREEN : AMBER);
        pinBtn.setBackground(roundedCard(CARD_HI, hasPin ? 0x554ADE80 : BORDER, dp(14)));
        focusable(pinBtn, dp(14));
        actionRow.addView(pinBtn);

        col.addView(actionRow, arlp);

        // Search Box
        EditText searchEt = WebActivity.field(this, "Buscar por sitio, dominio o usuario…", InputType.TYPE_CLASS_TEXT);
        searchEt.setSingleLine(true);
        searchEt.setTextColor(TEXT);
        searchEt.setHintTextColor(MUTED);
        searchEt.setTextSize(14f);
        searchEt.setBackground(null);
        searchEt.setPadding(dp(12), dp(10), dp(12), dp(10));
        iconize(searchEt, R.drawable.ic_search, ACCENT_LIGHT);
        searchEt.setTextColor(TEXT);
        searchEt.setText(searchQuery);
        searchEt.setSelection(searchQuery.length());
        searchEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                searchQuery = s.toString();
                renderEntries();
            }
        });

        LinearLayout searchWrap = new LinearLayout(this);
        searchWrap.setBackground(roundedCard(CARD, BORDER, dp(14)));
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(-1, -2);
        swlp.bottomMargin = dp(10);
        searchWrap.addView(searchEt, new LinearLayout.LayoutParams(-1, -2));
        col.addView(searchWrap, swlp);

        // Permanent Web Session Notice Card
        LinearLayout infoCard = new LinearLayout(this);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        infoCard.setBackground(roundedCard(0x1838BDF8, 0x4438BDF8, dp(12)));
        LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(-1, -2);
        iclp.bottomMargin = dp(12);
        infoCard.addView(text("🛡 Sesiones Web Permanentes Activas", 13f, ACCENT_LIGHT, true));
        infoCard.addView(text(
            "Todas las cuentas iniciadas en páginas web y YouTube se guardan cifradas en tu dispositivo para no cerrarse tras reiniciar.",
            11.5f, MUTED, false));
        col.addView(infoCard, iclp);

        listWrap = new LinearLayout(this);
        listWrap.setOrientation(LinearLayout.VERTICAL);
        col.addView(listWrap, new LinearLayout.LayoutParams(-1, -2));

        renderEntries();
    }

    private void renderEntries() {
        if (listWrap == null) return;
        listWrap.removeAllViews();
        List<PasswordVault.Entry> all = PasswordVault.listAll(this);
        String q = searchQuery.trim().toLowerCase(Locale.ROOT);
        int shown = 0;

        for (PasswordVault.Entry e : all) {
            if (!q.isEmpty()) {
                boolean match = e.domain.toLowerCase(Locale.ROOT).contains(q)
                    || e.label.toLowerCase(Locale.ROOT).contains(q)
                    || e.username.toLowerCase(Locale.ROOT).contains(q);
                if (!match) continue;
            }
            shown++;
            listWrap.addView(buildEntryCard(e));
        }

        if (shown == 0) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setPadding(dp(16), dp(18), dp(16), dp(18));
            empty.setBackground(roundedCard(CARD, BORDER, dp(14)));
            empty.addView(text(all.isEmpty() ? "Aún no hay contraseñas guardadas" : "Sin resultados para \"" + searchQuery + "\"",
                14.5f, TEXT, true));
            empty.addView(text(
                "Inicia sesión en cualquier página web desde NEXUS para guardarla en 1 toque, o toca '+ Nueva Contraseña'.",
                12f, MUTED, false));
            listWrap.addView(empty);
        }
    }

    private View buildEntryCard(PasswordVault.Entry e) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(13), dp(11), dp(13), dp(11));
        card.setBackground(roundedCard(CARD, BORDER, dp(14)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView domBadge = text(e.domain, 11f, ACCENT_LIGHT, true);
        domBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
        domBadge.setBackground(roundedCard(0x2238BDF8, 0x4438BDF8, dp(8)));
        top.addView(domBadge);

        if (e.updatedAt > 0L) {
            TextView dateTv = text(DateFormat.getDateInstance(DateFormat.SHORT).format(new Date(e.updatedAt)), 10.5f, MUTED, false);
            dateTv.setPadding(dp(8), 0, 0, 0);
            top.addView(dateTv);
        }
        card.addView(top);

        TextView title = text(e.label.isEmpty() ? e.domain : e.label, 15f, TEXT, true);
        title.setPadding(0, dp(6), 0, dp(2));
        card.addView(title);

        if (!e.username.isEmpty()) {
            card.addView(text("Usuario: " + e.username, 12.5f, MUTED, false));
        }

        boolean revealed = revealedIds.contains(e.id);
        TextView pwTv = text("Clave: " + (revealed ? e.password : "••••••••••••"), 12.5f, revealed ? GREEN : TEXT, revealed);
        pwTv.setPadding(0, dp(2), 0, dp(8));
        card.addView(pwTv);

        LinearLayout acts = new LinearLayout(this);
        acts.setGravity(Gravity.CENTER_VERTICAL);

        TextView eyeBtn = chip(v -> withPinUnlocked(() -> {
            if (!revealedIds.remove(e.id)) revealedIds.add(e.id);
            renderEntries();
        }));
        eyeBtn.setText(revealed ? "🙈 Ocultar" : "👁 Ver");
        eyeBtn.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
        acts.addView(eyeBtn);

        TextView copyPass = chip(v -> withPinUnlocked(() -> {
            copyClip("Clave " + e.domain, e.password);
            toast("✓ Contraseña copiada");
        }));
        copyPass.setText("📋 Clave");
        copyPass.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
        acts.addView(copyPass);

        if (!e.username.isEmpty()) {
            TextView copyUsr = chip(v -> {
                copyClip("Usuario " + e.domain, e.username);
                toast("✓ Usuario copiado");
            });
            copyUsr.setText("👤");
            copyUsr.setContentDescription("Copiar usuario");
            copyUsr.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
            acts.addView(copyUsr);
        }

        TextView openWeb = chip(v -> {
            String target = !e.url.isEmpty() ? e.url : ("https://" + e.domain);
            startActivity(WebActivity.open(this, e.label, target, target).putExtra("showUrlBar", true));
        });
        openWeb.setText("🌐");
        openWeb.setContentDescription("Abrir sitio web");
        openWeb.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
        acts.addView(openWeb);

        TextView editBtn = chip(v -> withPinUnlocked(() -> openEntryDialog(e)));
        editBtn.setText("✏");
        editBtn.setContentDescription("Editar");
        editBtn.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
        acts.addView(editBtn);

        TextView delBtn = chip(v -> new AlertDialog.Builder(this)
            .setTitle("Eliminar contraseña")
            .setMessage("¿Eliminar la cuenta guardada de " + e.domain + "?")
            .setPositiveButton(R.string.home_remove, (d, w) -> {
                PasswordVault.deleteEntry(this, e.id);
                revealedIds.remove(e.id);
                build();
                toast("✓ Eliminada");
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show());
        delBtn.setText("🗑");
        delBtn.setContentDescription("Eliminar");
        delBtn.setBackground(roundedCard(CARD_HI, 0x44F43F5E, dp(12)));
        acts.addView(delBtn);

        card.addView(acts);
        return card;
    }

    private void withPinUnlocked(Runnable action) {
        if (sessionUnlocked || !PasswordVault.hasMasterPin(this)) {
            action.run();
            return;
        }
        EditText pinEt = WebActivity.field(this, "PIN maestro (mín. 4 dígitos)",
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
            .setTitle("🔐 Verificar PIN Maestro")
            .setView(WebActivity.box(this, pinEt))
            .setPositiveButton("Desbloquear", (d, w) -> {
                if (PasswordVault.verifyMasterPin(this, pinEt.getText().toString())) {
                    sessionUnlocked = true;
                    action.run();
                } else {
                    toast("PIN incorrecto");
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void showPinConfigDialog() {
        boolean hasPin = PasswordVault.hasMasterPin(this);
        if (hasPin) {
            withPinUnlocked(() -> new AlertDialog.Builder(this)
                .setTitle("🔐 PIN Maestro de Bóveda")
                .setItems(new String[]{"Cambiar PIN Maestro", "Desactivar PIN Maestro"}, (d, idx) -> {
                    if (idx == 0) promptSetNewPin();
                    else {
                        PasswordVault.clearMasterPin(this);
                        sessionUnlocked = true;
                        build();
                        toast("PIN Maestro desactivado");
                    }
                })
                .setNegativeButton(R.string.home_close, null)
                .show());
        } else {
            promptSetNewPin();
        }
    }

    private void promptSetNewPin() {
        EditText p1 = WebActivity.field(this, "Nuevo PIN (4+ dígitos)",
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        EditText p2 = WebActivity.field(this, "Repite el PIN",
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
            .setTitle("🔐 Configurar PIN Maestro")
            .setMessage("Protege la visualización, copia y edición de tus contraseñas.")
            .setView(WebActivity.box(this, p1, p2))
            .setPositiveButton("Guardar PIN", (d, w) -> {
                String a = p1.getText().toString().trim();
                String b = p2.getText().toString().trim();
                if (a.length() < 4 || !a.equals(b)) {
                    toast("El PIN debe tener al menos 4 dígitos y coincidir.");
                    return;
                }
                if (PasswordVault.setMasterPin(this, a)) {
                    sessionUnlocked = true;
                    build();
                    toast("✓ PIN Maestro activado");
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void showGeneratorDialog() {
        final String[] generated = {PasswordVault.generateStrongPassword(16)};
        EditText out = WebActivity.field(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        out.setText(generated[0]);
        new AlertDialog.Builder(this)
            .setTitle("🎲 Generador de Contraseña Segura")
            .setView(WebActivity.box(this, out))
            .setPositiveButton("Copiar y Guardar", (d, w) -> {
                String pw = out.getText().toString();
                copyClip("NEXUS Generated Password", pw);
                toast("✓ Copiada al portapapeles");
                PasswordVault.Entry draft = new PasswordVault.Entry();
                draft.password = pw;
                openEntryDialog(draft);
            })
            .setNeutralButton("Otra clave", (d, w) -> showGeneratorDialog())
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private void openEntryDialog(PasswordVault.Entry existing) {
        boolean isEdit = existing != null && !existing.id.isEmpty();
        EditText domEt = WebActivity.field(this, "Sitio web o dominio (ej. netflix.com)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText lblEt = WebActivity.field(this, "Nombre / etiqueta (opcional)", InputType.TYPE_CLASS_TEXT);
        EditText usrEt = WebActivity.field(this, "Usuario o correo", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText passEt = WebActivity.field(this, "Contraseña", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        if (existing != null) {
            domEt.setText(!existing.url.isEmpty() ? existing.url : existing.domain);
            lblEt.setText(existing.label);
            usrEt.setText(existing.username);
            passEt.setText(existing.password);
        }
        new AlertDialog.Builder(this)
            .setTitle(isEdit ? "✏ Editar Contraseña" : "🔑 Guardar Nueva Contraseña")
            .setView(WebActivity.box(this, domEt, lblEt, usrEt, passEt))
            .setPositiveButton("Guardar", (d, w) -> {
                String dom = domEt.getText().toString().trim();
                String pass = passEt.getText().toString();
                if (dom.isEmpty() || pass.isEmpty()) {
                    toast("Completa al menos el sitio y la contraseña");
                    return;
                }
                PasswordVault.upsertEntry(this,
                    isEdit ? existing.id : "",
                    dom,
                    lblEt.getText().toString().trim(),
                    usrEt.getText().toString().trim(),
                    pass,
                    "");
                build();
                toast("✓ Guardada en bóveda cifrada");
            })
            .setNeutralButton("🎲 Generar", (d, w) -> {
                PasswordVault.Entry draft = new PasswordVault.Entry();
                if (existing != null) draft.id = existing.id;
                draft.url = domEt.getText().toString().trim();
                draft.label = lblEt.getText().toString().trim();
                draft.username = usrEt.getText().toString().trim();
                draft.password = PasswordVault.generateStrongPassword(16);
                openEntryDialog(draft);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void copyClip(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null && text != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }
}
