package uz.uzcloud.keycloak.tface;

class TfaceException extends Exception {

    TfaceException(String message) {
        super(message);
    }

    TfaceException(String message, Throwable cause) {
        super(message, cause);
    }
}
