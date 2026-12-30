package kz.logisticonly.common;

import org.springframework.http.HttpStatus;

public final class ApiException extends RuntimeException {
    final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public static ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND, "Запись не найдена"); }
    public static ApiException denied() { return new ApiException(HttpStatus.FORBIDDEN, "Недостаточно прав"); }
    public static ApiException conflict(String message) { return new ApiException(HttpStatus.CONFLICT, message); }
    public static ApiException invalid(String message) { return new ApiException(HttpStatus.BAD_REQUEST, message); }
}
