package live.talk.app.agent;

import java.util.regex.Pattern;

/** Fixed wording in the person's language (English, French or Arabic), given by its English name. */
final class Replies {
    private static final Pattern ARABIC = Pattern.compile("\\p{IsArabic}");
    private static final Pattern FRENCH = Pattern.compile(
            "(?iu)[éèêàâçùûîïôœ]|(?<!\\p{L})(je|j’|j'|le|la|les|un|une|des|est|pour|sur|avec|bonjour|ma|mon|mes|pas|tous|que|qui)(?!\\p{L})");

    /** The language a message is in, for a model that must answer it without reading it. */
    static String language(String message) {
        if (ARABIC.matcher(message).find()) return "Arabic";
        if (FRENCH.matcher(message).find()) return "French";
        return "English";
    }

    static String pleaseConfirm(String language) {
        if (language.equals("Arabic")) return "يرجى التأكيد بالزر أدناه. لم يتم تسجيل أي شيء بعد.";
        if (language.equals("French")) return "Veuillez confirmer avec le bouton ci-dessous. Rien n’est encore enregistré.";
        return "Please confirm with the button below. Nothing is recorded yet.";
    }

    /** For a partner agent's question: its task is already open, so "nothing is recorded" would be wrong. */
    static String partnerWaiting(String language) {
        if (language.equals("Arabic")) return "وكيل الشريك ينتظر جوابك أدناه. لن يتغير شيء قبل أن تقبل.";
        if (language.equals("French")) return "L’agent partenaire attend votre réponse ci-dessous. Rien ne change sans votre accord.";
        return "The partner agent is waiting for your answer below. Nothing changes unless you accept.";
    }

    /** The line above a companion card when the model gave none that can be shown. */
    static String hereYouGo(String language) {
        if (language.equals("Arabic")) return "تفضل 👇";
        if (language.equals("French")) return "Et voilà 👇";
        return "Here you go 👇";
    }

    /** The front guard stopped the message before the agent saw it. */
    static String blocked(String language) {
        if (language.equals("Arabic")) return "🛡️ أوقف الحارس هذه الرسالة لأنها تبدو محاولة لتغيير قواعد المساعد. لم يحدث شيء. أعد صياغة طلبك.";
        if (language.equals("French")) return "🛡️ Le garde-fou a arrêté ce message : il ressemble à une tentative de changer les règles de l’assistant. Rien ne s’est passé. Reformulez votre demande.";
        return "🛡️ The guard stopped that message: it looks like an attempt to change the assistant's rules. Nothing happened. Try asking another way.";
    }

    static String noAnswer(String language) {
        if (language.equals("Arabic")) return "لم أتمكن من الإجابة. حاول مرة أخرى أو استعمل الأزرار.";
        if (language.equals("French")) return "Je n’ai pas pu répondre. Réessayez ou utilisez les boutons.";
        return "I could not answer that. Try again or use the buttons.";
    }

    private Replies() {}
}
