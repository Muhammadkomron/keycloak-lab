package uz.uzcloud.keycloak.smsauth;

public class SmsGatewayException extends Exception {

    public SmsGatewayException(String message) {
        super(message);
    }

    public SmsGatewayException(String message, Throwable cause) {
        super(message, cause);
    }
}
