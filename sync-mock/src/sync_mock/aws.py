"""The Lambda handler behind API Gateway's HTTP API (payload format 2.0). Log lines go to CloudWatch."""

from __future__ import annotations

import base64
import binascii
import json
import os

from .routes import Request, handle

_store = None


def _the_store():
    """One store per container, built on the first request from `TABLE_NAME` and `PAGE_SIZE`."""
    global _store
    if _store is None:
        import boto3

        from .dynamo import DynamoStore

        table = boto3.resource("dynamodb").Table(os.environ["TABLE_NAME"])
        _store = DynamoStore(table, page_size=int(os.environ.get("PAGE_SIZE", "50")))
    return _store


def handler(event: dict, context) -> dict:
    http = event["requestContext"]["http"]
    headers = {k.lower(): v for k, v in (event.get("headers") or {}).items()}
    body, problem = event.get("body"), None
    raw = None
    if body is not None:
        try:
            raw = base64.b64decode(body, validate=True) if event.get("isBase64Encoded") else body.encode()
        except binascii.Error:
            problem = "body is not valid base64"
    request = Request(
        method=http["method"],
        path=event.get("rawPath") or http["path"],
        query=event.get("rawQueryString") or "",
        authorization=headers.get("authorization"),
        body=raw,
        problem=problem,
    )
    status, reply = handle(_the_store(), request, print, os.environ.get("VERBOSE") == "1")
    return {"statusCode": status, "headers": {"content-type": "application/json"}, "body": json.dumps(reply)}
