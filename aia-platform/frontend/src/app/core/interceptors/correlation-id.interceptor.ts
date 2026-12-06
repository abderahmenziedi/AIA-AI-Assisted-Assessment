import { HttpInterceptorFn } from '@angular/common/http';

/**
 * Attaches a client-generated correlation ID to every outgoing request.
 * The backend echoes it in logs and error responses (X-Request-Id),
 * making any failure traceable end to end.
 */
export const correlationIdInterceptor: HttpInterceptorFn = (req, next) => {
  return next(
    req.clone({
      setHeaders: { 'X-Request-Id': crypto.randomUUID() },
    }),
  );
};
