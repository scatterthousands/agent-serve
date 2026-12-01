import json
import logging
import os
import time
from collections import Counter
from collections.abc import Iterator
from contextlib import contextmanager, nullcontext

from opentelemetry.trace import Status, StatusCode

logger = logging.getLogger("uvicorn.error")


class Telemetry:
    def __init__(self):
        self.provider = None
        self.tracer = None
        self.outcomes: Counter[str] = Counter()
        if os.getenv("OTEL_EXPORTER_OTLP_ENDPOINT") or os.getenv(
            "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT"
        ):
            from opentelemetry.exporter.otlp.proto.http.trace_exporter import OTLPSpanExporter
            from opentelemetry.sdk.resources import Resource
            from opentelemetry.sdk.trace import TracerProvider
            from opentelemetry.sdk.trace.export import BatchSpanProcessor

            self.provider = TracerProvider(
                resource=Resource.create({"service.name": "smartshop-agent"})
            )
            self.provider.add_span_processor(BatchSpanProcessor(OTLPSpanExporter()))
            self.tracer = self.provider.get_tracer("smartshop.agent")

    def close(self) -> None:
        if self.provider is not None:
            self.provider.shutdown()

    def log(self, event: str, **attributes: object) -> None:
        logger.info(json.dumps({"event": event, **attributes}, ensure_ascii=False))

    @contextmanager
    def span(self, operation: str, **attributes: str) -> Iterator[None]:
        start = time.monotonic()
        status = "ok"
        scope = (
            self.tracer.start_as_current_span(
                operation,
                attributes=attributes,
                record_exception=False,
                set_status_on_exception=False,
            )
            if self.tracer
            else nullcontext()
        )
        with scope as span:
            try:
                yield
            except BaseException as error:
                status = getattr(error, "code", type(error).__name__)
                if span is not None:
                    span.set_status(Status(StatusCode.ERROR, status))
                raise
            finally:
                self.outcomes[f"{operation}.{status}"] += 1
                self.log(
                    operation,
                    status=status,
                    durationMs=round((time.monotonic() - start) * 1000),
                    **attributes,
                )
