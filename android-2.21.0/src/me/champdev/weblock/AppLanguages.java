package me.champdev.weblock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Exact catalog of the 100 most spoken languages in the world (2025-2026)
 * requested for NEXUS OS UI localization & downloadable translation packs.
 */
final class AppLanguages {

    static final String PREF_APP_LANG = "app_lang";
    static final String AUTO = "auto";

    static final class LangInfo {
        final int rank;
        final String nameEs;
        final String nativeName;
        final String bcp47;
        final String translateCode;
        final String androidQualifier;

        LangInfo(int rank, String nameEs, String nativeName, String bcp47, String translateCode, String androidQualifier) {
            this.rank = rank;
            this.nameEs = nameEs;
            this.nativeName = nativeName;
            this.bcp47 = bcp47;
            this.translateCode = translateCode;
            this.androidQualifier = androidQualifier;
        }

        String displayLabel() {
            if (nameEs.equalsIgnoreCase(nativeName)) {
                return rank + ". " + nameEs + " (" + bcp47 + ")";
            }
            return rank + ". " + nameEs + " · " + nativeName + " (" + bcp47 + ")";
        }

        boolean matchesQuery(String q) {
            if (q == null || q.trim().isEmpty()) return true;
            String n = q.trim().toLowerCase(Locale.ROOT);
            return nameEs.toLowerCase(Locale.ROOT).contains(n)
                || nativeName.toLowerCase(Locale.ROOT).contains(n)
                || bcp47.toLowerCase(Locale.ROOT).contains(n)
                || translateCode.toLowerCase(Locale.ROOT).contains(n)
                || String.valueOf(rank).equals(n);
        }
    }

    static final List<LangInfo> ALL = Collections.unmodifiableList(Arrays.asList(
        new LangInfo(1, "Inglés", "English", "en", "en", ""),
        new LangInfo(2, "Chino mandarín", "中文 (普通话)", "zh-Hans", "zh-CN", "b+zh+Hans"),
        new LangInfo(3, "Hindi", "हिन्दी", "hi", "hi", "hi"),
        new LangInfo(4, "Español", "Español", "es", "es", "es"),
        new LangInfo(5, "Árabe estándar", "العربية الفصحى", "ar", "ar", "ar"),
        new LangInfo(6, "Francés", "Français", "fr", "fr", "fr"),
        new LangInfo(7, "Urdu", "اردو", "ur", "ur", "ur"),
        new LangInfo(8, "Bengalí", "বাংলা", "bn", "bn", "bn"),
        new LangInfo(9, "Portugués", "Português", "pt", "pt", "pt"),
        new LangInfo(10, "Punyabí", "ਪੰਜਾਬੀ", "pa", "pa", "pa"),
        new LangInfo(11, "Ruso", "Русский", "ru", "ru", "ru"),
        new LangInfo(12, "Suajili", "Kiswahili", "sw", "sw", "sw"),
        new LangInfo(13, "Indonesio", "Bahasa Indonesia", "id", "id", "in"),
        new LangInfo(14, "Alemán estándar", "Deutsch", "de", "de", "de"),
        new LangInfo(15, "Japonés", "日本語", "ja", "ja", "ja"),
        new LangInfo(16, "Telugu", "తెలుగు", "te", "te", "te"),
        new LangInfo(17, "Maratí", "मराठी", "mr", "mr", "mr"),
        new LangInfo(18, "Javanés", "Basa Jawa", "jv", "jw", "jv"),
        new LangInfo(19, "Persa", "فارسی", "fa", "fa", "fa"),
        new LangInfo(20, "Tamil", "தமிழ்", "ta", "ta", "ta"),
        new LangInfo(21, "Vietnamita", "Tiếng Việt", "vi", "vi", "vi"),
        new LangInfo(22, "Turco", "Türkçe", "tr", "tr", "tr"),
        new LangInfo(23, "Chino wu", "吴语", "wuu", "zh-CN", "b+wuu"),
        new LangInfo(24, "Cantonés (yue)", "粵語", "yue", "yue", "b+yue"),
        new LangInfo(25, "Coreano", "한국어", "ko", "ko", "ko"),
        new LangInfo(26, "Árabe egipcio", "مصري", "arz", "ar", "b+arz"),
        new LangInfo(27, "Filipino (tagalo)", "Filipino / Tagalog", "fil", "tl", "b+fil"),
        new LangInfo(28, "Guyaratí", "ગુજરાતી", "gu", "gu", "gu"),
        new LangInfo(29, "Italiano", "Italiano", "it", "it", "it"),
        new LangInfo(30, "Pastún", "پښتو", "ps", "ps", "ps"),
        new LangInfo(31, "Tailandés", "ไทย", "th", "th", "th"),
        new LangInfo(32, "Canarés", "ಕನ್ನಡ", "kn", "kn", "kn"),
        new LangInfo(33, "Pidgin nigeriano", "Naijá", "pcm", "en", "b+pcm"),
        new LangInfo(34, "Malabar", "മലയാളം", "ml", "ml", "ml"),
        new LangInfo(35, "Odia", "ଓଡ଼ିଆ", "or", "or", "or"),
        new LangInfo(36, "Árabe levantino", "شامي", "apc", "ar", "b+apc"),
        new LangInfo(37, "Amárico", "አማርኛ", "am", "am", "am"),
        new LangInfo(38, "Oromo", "Afaan Oromoo", "om", "om", "om"),
        new LangInfo(39, "Hausa", "Hausa", "ha", "ha", "ha"),
        new LangInfo(40, "Sindhi", "سنڌي", "sd", "sd", "sd"),
        new LangInfo(41, "Chino xiang", "湘语", "hsn", "zh-CN", "b+hsn"),
        new LangInfo(42, "Polaco", "Polski", "pl", "pl", "pl"),
        new LangInfo(43, "Chino min nan", "閩南語", "nan", "zh-TW", "b+nan"),
        new LangInfo(44, "Árabe argelino", "دارجة جزائرية", "arq", "ar", "b+arq"),
        new LangInfo(45, "Malayo", "Bahasa Melayu", "ms", "ms", "ms"),
        new LangInfo(46, "Bhojpuri", "भोजपुरी", "bho", "bho", "b+bho"),
        new LangInfo(47, "Birmano", "မြန်မာဘာသာ", "my", "my", "my"),
        new LangInfo(48, "Chino hakka", "客家話", "hak", "zh-TW", "b+hak"),
        new LangInfo(49, "Uzbeko", "Oʻzbekcha", "uz", "uz", "uz"),
        new LangInfo(50, "Sundanés", "Basa Sunda", "su", "su", "su"),
        new LangInfo(51, "Árabe marroquí", "الدارجة المغربية", "ary", "ar", "b+ary"),
        new LangInfo(52, "Azerbaiyano", "Azərbaycan dili", "az", "az", "az"),
        new LangInfo(53, "Neerlandés", "Nederlands", "nl", "nl", "nl"),
        new LangInfo(54, "Yoruba", "Èdè Yorùbá", "yo", "yo", "yo"),
        new LangInfo(55, "Árabe sudanés", "عربي سوداني", "apd", "ar", "b+apd"),
        new LangInfo(56, "Igbo", "Asụsụ Igbo", "ig", "ig", "ig"),
        new LangInfo(57, "Saraiki", "سرائیکی", "skr", "pa", "b+skr"),
        new LangInfo(58, "Malgache", "Malagasy", "mg", "mg", "mg"),
        new LangInfo(59, "Awadhi", "अवधी", "awa", "hi", "b+awa"),
        new LangInfo(60, "Cebuano", "Binisaya", "ceb", "ceb", "b+ceb"),
        new LangInfo(61, "Ucraniano", "Українська", "uk", "uk", "uk"),
        new LangInfo(62, "Somalí", "Soomaali", "so", "so", "so"),
        new LangInfo(63, "Chino gan", "贛語", "gan", "zh-CN", "b+gan"),
        new LangInfo(64, "Bávaro", "Boarisch", "bar", "de", "b+bar"),
        new LangInfo(65, "Nepalí", "नेपाली", "ne", "ne", "ne"),
        new LangInfo(66, "Maithili", "मैथिली", "mai", "mai", "b+mai"),
        new LangInfo(67, "Rumano", "Română", "ro", "ro", "ro"),
        new LangInfo(68, "Nyanja", "Chichewa", "ny", "ny", "ny"),
        new LangInfo(69, "Assamés", "অসমীয়া", "as", "as", "as"),
        new LangInfo(70, "Madurés", "Bhâsa Madhurâ", "mad", "id", "b+mad"),
        new LangInfo(71, "Rangpuri", "রংপুরী", "rkt", "bn", "b+rkt"),
        new LangInfo(72, "Haryanvi", "हरियाणवी", "bgc", "hi", "b+bgc"),
        new LangInfo(73, "Magahi", "मगही", "mag", "hi", "b+mag"),
        new LangInfo(74, "Marwari", "मारवाड़ी", "mwr", "hi", "b+mwr"),
        new LangInfo(75, "Isan (tailandés nororiental)", "ภาษาอีสาน", "tts", "th", "b+tts"),
        new LangInfo(76, "Fulfulde nigeriano", "Fulfulde", "fuv", "ff", "b+fuv"),
        new LangInfo(77, "Chhattisgarhi", "छत्तीसगढ़ी", "hne", "hi", "b+hne"),
        new LangInfo(78, "Zulú", "isiZulu", "zu", "zu", "zu"),
        new LangInfo(79, "Jemer", "ភាសាខ្មែរ", "km", "km", "km"),
        new LangInfo(80, "Sinhala", "සිංහල", "si", "si", "si"),
        new LangInfo(81, "Kazajo", "Қазақ тілі", "kk", "kk", "kk"),
        new LangInfo(82, "Deccani", "دکنی", "dcc", "ur", "b+dcc"),
        new LangInfo(83, "Shona", "chiShona", "sn", "sn", "sn"),
        new LangInfo(84, "Akan", "Akan / Twi", "ak", "ak", "ak"),
        new LangInfo(85, "Wólof", "Wolof", "wo", "wo", "wo"),
        new LangInfo(86, "Sueco", "Svenska", "sv", "sv", "sv"),
        new LangInfo(87, "Kurdo", "Kurdî", "ku", "ku", "ku"),
        new LangInfo(88, "Kinyarwanda", "Ikinyarwanda", "rw", "rw", "rw"),
        new LangInfo(89, "Checo", "Čeština", "cs", "cs", "cs"),
        new LangInfo(90, "Quechua", "Runasimi", "qu", "qu", "qu"),
        new LangInfo(91, "Húngaro", "Magyar", "hu", "hu", "hu"),
        new LangInfo(92, "Bajo alemán", "Plattdüütsch", "nds", "de", "b+nds"),
        new LangInfo(93, "Tayiko", "Тоҷикӣ", "tg", "tg", "tg"),
        new LangInfo(94, "Bambara", "Bamanankan", "bm", "bm", "bm"),
        new LangInfo(95, "Xhosa", "isiXhosa", "xh", "xh", "xh"),
        new LangInfo(96, "Griego", "Ελληνικά", "el", "el", "el"),
        new LangInfo(97, "Umbundu", "Úmbúndú", "umb", "pt", "b+umb"),
        new LangInfo(98, "Ilocano", "Ilokano", "ilo", "ilo", "b+ilo"),
        new LangInfo(99, "Luba-Lulua", "Tshiluba", "lua", "fr", "b+lua"),
        new LangInfo(100, "Árabe tunecino", "تونسي", "aeb", "ar", "b+aeb")
    ));

    private AppLanguages() { }

    static LangInfo findByTag(String raw) {
        if (raw == null || raw.trim().isEmpty() || AUTO.equalsIgnoreCase(raw.trim())) return null;
        String clean = raw.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        if ("in".equals(clean)) clean = "id";
        if ("iw".equals(clean)) clean = "he";
        if ("zh".equals(clean) || "zh-cn".equals(clean) || "zh-sg".equals(clean)) clean = "zh-hans";
        if ("tl".equals(clean)) clean = "fil";
        for (LangInfo li : ALL) {
            if (li.bcp47.toLowerCase(Locale.ROOT).equals(clean)) return li;
        }
        int dash = clean.indexOf('-');
        String base = dash > 0 ? clean.substring(0, dash) : clean;
        for (LangInfo li : ALL) {
            if (li.bcp47.toLowerCase(Locale.ROOT).equals(base)
                || li.translateCode.toLowerCase(Locale.ROOT).equals(base)) {
                return li;
            }
        }
        return null;
    }

    static LangInfo resolve(String prefTag) {
        LangInfo chosen = findByTag(prefTag);
        if (chosen != null) return chosen;
        Locale sys = Locale.getDefault();
        chosen = findByTag(sys.toLanguageTag());
        if (chosen != null) return chosen;
        chosen = findByTag(sys.getLanguage());
        if (chosen != null) return chosen;
        return ALL.get(3); // Español fallback
    }

    static List<LangInfo> filter(String query) {
        List<LangInfo> out = new ArrayList<>();
        for (LangInfo li : ALL) {
            if (li.matchesQuery(query)) out.add(li);
        }
        return out;
    }
}
