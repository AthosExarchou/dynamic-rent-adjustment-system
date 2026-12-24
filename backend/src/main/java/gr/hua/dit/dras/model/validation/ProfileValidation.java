package gr.hua.dit.dras.model.validation;

public final class ProfileValidation {

    public static final int NAME_MAX_LENGTH = 20;
    public static final String PHONE_NUMBER_PATTERN = "^\\+?[0-9. ()-]{7,25}$";

    private ProfileValidation() {
    }

    public static String trim(String value) {
        return value != null ? value.trim() : null;
    }

    public static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public static boolean isValidNameOrBlank(String value) {
        return isBlank(value) || value.length() <= NAME_MAX_LENGTH;
    }

    public static boolean isValidPhoneOrBlank(String value) {
        return isBlank(value) || value.matches(PHONE_NUMBER_PATTERN);
    }
}
