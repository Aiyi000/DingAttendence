package com.attendance.security;

/** 未登录或登录已过期 -> HTTP 401。 */
public class UnauthorizedException extends RuntimeException {
    public UnauthorizedException(String message) { super(message); }
}
