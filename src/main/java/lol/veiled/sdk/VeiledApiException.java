package lol.veiled.sdk;

public class VeiledApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int statusCode;
    private final int errorCode;
    private final String responseBody;

    public VeiledApiException(int statusCode, int errorCode, String message, String responseBody) {
        super("Veiled API error " + statusCode + (errorCode != 0 ? " (code " + errorCode + ")" : "") + ": " + message);
        this.statusCode = statusCode;
        this.errorCode = errorCode;
        this.responseBody = responseBody;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public int getErrorCode() {
        return errorCode;
    }

    public String getResponseBody() {
        return responseBody;
    }
}
