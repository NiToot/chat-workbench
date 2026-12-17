package org.example.workbench;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import java.util.Map;

public class ApiError extends RuntimeException {
    final int status;final String code; final Map<String,Object> details;
    ApiError(int status,String code){this(status,code,Map.of());}
    ApiError(int status,String code,Map<String,Object> details){super(code,null,false,false);this.status=status;this.code=code;this.details=details;}
    static void require(boolean okay,int status,String code){if(!okay)throw new ApiError(status,code);}
}
@RestControllerAdvice
class SafeErrors {
    @ExceptionHandler(ApiError.class) ResponseEntity<?> known(ApiError e){var payload=new java.util.LinkedHashMap<String,Object>(e.details);payload.put("code",e.code);return ResponseEntity.status(e.status).contentType(MediaType.APPLICATION_JSON).body(payload);}
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class,IllegalArgumentException.class}) ResponseEntity<?> invalid(Exception e){return ResponseEntity.badRequest().body(Map.of("code","INVALID_INPUT"));}
    @ExceptionHandler({NoResourceFoundException.class,NoHandlerFoundException.class}) ResponseEntity<?> missing(Exception e){return ResponseEntity.status(404).body(Map.of("code","NOT_FOUND"));}
    @ExceptionHandler(Exception.class) ResponseEntity<?> unexpected(Exception e){return ResponseEntity.status(500).body(Map.of("code","INTERNAL_ERROR"));}
}
