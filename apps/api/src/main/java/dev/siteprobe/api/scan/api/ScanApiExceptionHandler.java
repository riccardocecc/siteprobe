package dev.siteprobe.api.scan.api;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import dev.siteprobe.api.scan.api.ScanApiModels.InvalidParam;
import dev.siteprobe.api.scan.api.ScanApiModels.ProblemDetails;
import dev.siteprobe.api.scan.orchestration.ScanAlreadyTerminalException;
import dev.siteprobe.api.scan.orchestration.ScanAuthorizationException;
import dev.siteprobe.api.scan.orchestration.ScanNotFoundException;
import dev.siteprobe.api.scan.orchestration.ScanSubmissionException;

@RestControllerAdvice(assignableTypes = ScanController.class)
public class ScanApiExceptionHandler {

	private static final Logger LOGGER = LoggerFactory.getLogger(ScanApiExceptionHandler.class);
	private static final String CORRELATION_HEADER = "X-Correlation-Id";

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<ProblemDetails> validation(
			MethodArgumentNotValidException exception,
			HttpServletRequest request) {
		List<InvalidParam> invalidParams = exception.getBindingResult().getFieldErrors().stream()
			.map(ScanApiExceptionHandler::invalidParam)
			.sorted(Comparator.comparing(InvalidParam::name))
			.toList();
		return problem(
				HttpStatus.BAD_REQUEST,
				"VALIDATION_FAILED",
				"Request validation failed",
				"One or more request parameters are invalid.",
				invalidParams,
				request);
	}

	@ExceptionHandler({HandlerMethodValidationException.class, ConstraintViolationException.class})
	ResponseEntity<ProblemDetails> methodValidation(Exception exception, HttpServletRequest request) {
		return problem(
				HttpStatus.BAD_REQUEST,
				"VALIDATION_FAILED",
				"Request validation failed",
				"One or more request parameters are invalid.",
				List.of(),
				request);
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<ProblemDetails> malformedJson(
			HttpMessageNotReadableException exception,
			HttpServletRequest request) {
		return problem(
				HttpStatus.BAD_REQUEST,
				"MALFORMED_JSON",
				"Malformed JSON request",
				"The request body could not be parsed.",
				List.of(),
				request);
	}

	@ExceptionHandler(ScanSubmissionException.class)
	ResponseEntity<ProblemDetails> submission(
			ScanSubmissionException exception,
			HttpServletRequest request) {
		return problem(
				HttpStatus.BAD_REQUEST,
				exception.code(),
				"Scan request rejected",
				exception.getMessage(),
				List.of(),
				request);
	}

	@ExceptionHandler({ScanNotFoundException.class, ScanAuthorizationException.class})
	ResponseEntity<ProblemDetails> notFound(Exception exception, HttpServletRequest request) {
		return problem(
				HttpStatus.NOT_FOUND,
				"SCAN_NOT_FOUND",
				"Scan not found",
				"The scan does not exist or the supplied token is not valid.",
				List.of(),
				request);
	}

	@ExceptionHandler(ScanAlreadyTerminalException.class)
	ResponseEntity<ProblemDetails> terminal(
			ScanAlreadyTerminalException exception,
			HttpServletRequest request) {
		return problem(
				HttpStatus.CONFLICT,
				"SCAN_ALREADY_TERMINAL",
				"Scan is already terminal",
				exception.getMessage(),
				List.of(),
				request);
	}

	@ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingRequestHeaderException.class})
	ResponseEntity<ProblemDetails> invalidRequest(Exception exception, HttpServletRequest request) {
		return problem(
				HttpStatus.BAD_REQUEST,
				"INVALID_REQUEST",
				"Invalid request",
				"A path, query or header parameter is invalid or missing.",
				List.of(),
				request);
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<ProblemDetails> unexpected(Exception exception, HttpServletRequest request) {
		LOGGER.error("Unhandled scan API error for {}", request.getRequestURI(), exception);
		return problem(
				HttpStatus.INTERNAL_SERVER_ERROR,
				"INTERNAL_ERROR",
				"Internal server error",
				"The request could not be completed.",
				List.of(),
				request);
	}

	private static InvalidParam invalidParam(FieldError error) {
		String reason = error.getDefaultMessage() == null ? "is invalid" : error.getDefaultMessage();
		return new InvalidParam(error.getField(), reason);
	}

	private static ResponseEntity<ProblemDetails> problem(
			HttpStatus status,
			String code,
			String title,
			String detail,
			List<InvalidParam> invalidParams,
			HttpServletRequest request) {
		String correlationId = correlationId(request);
		ProblemDetails body = new ProblemDetails(
				"https://siteprobe.dev/problems/" + code.toLowerCase().replace('_', '-'),
				title,
				status.value(),
				code,
				detail,
				request.getRequestURI(),
				correlationId,
				invalidParams);
		return ResponseEntity.status(status)
			.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE)
			.header(CORRELATION_HEADER, correlationId)
			.body(body);
	}

	private static String correlationId(HttpServletRequest request) {
		String supplied = request.getHeader(CORRELATION_HEADER);
		return supplied != null && supplied.matches("[A-Za-z0-9._:-]{1,128}")
				? supplied
				: UUID.randomUUID().toString();
	}
}
