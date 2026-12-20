package io.github.abiodundotdev.bnpl.api;

import io.github.abiodundotdev.bnpl.domain.PlanRuleException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps failures to RFC 7807 problem details. */
@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler(PlanRuleException.class)
    ProblemDetail rule(PlanRuleException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
    }

    @ExceptionHandler(PlanService.PlanNotFoundException.class)
    ProblemDetail notFound(PlanService.PlanNotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    ProblemDetail conflict(ObjectOptimisticLockingFailureException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The plan changed while this request was processed; retry.");
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ProblemDetail header(MissingRequestHeaderException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getHeaderName() + " header is required.");
    }
}
