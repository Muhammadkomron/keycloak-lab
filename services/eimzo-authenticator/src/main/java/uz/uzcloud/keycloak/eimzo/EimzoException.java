package uz.uzcloud.keycloak.eimzo;

/** Anything that stops us getting an answer out of E-IMZO-SERVER. */
class EimzoException extends Exception {

    EimzoException(String message) {
        super(message);
    }

    EimzoException(String message, Throwable cause) {
        super(message, cause);
    }
}
