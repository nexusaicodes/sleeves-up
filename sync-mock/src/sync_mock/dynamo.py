"""The deployed mock's state, in one DynamoDB table keyed `PK`/`SK`.

    EMAIL#<email>  / EMAIL      accountId, ttl
    ACCOUNT#<id>   / META       seq, lease, leaseVersion, ttl
    ACCOUNT#<id>   / BATCH#<seq, 10 digits>   record, ttl
    ACCOUNT#<id>   / PUSH#<device>            token, ttl
    ACCOUNT#<id>   / DEVICE#<device>          name, platform, lastSeenAt, ttl
    TOKEN#<token>  / TOKEN      accountId, deviceId, email, ttl

Every item carries its account's `ttl` (epoch seconds, sign-up plus `days`), so an account expires
as a whole: past it, a token reads as signed out and the email signs up afresh under a new account
id. DynamoDB's TTL deletes lazily, so expiry is decided here from `ttl`, never from an item's
absence, and leftovers of an expired account are never read.

Lambda may run requests side by side, so each read-modify-write is conditional and retried: a push
moves `seq` and writes its batch in one transaction, so a batch is visible exactly when its seq is;
a lease write requires the `leaseVersion` it read.
"""

from __future__ import annotations

import secrets
import uuid

from boto3.dynamodb.conditions import Key
from botocore.exceptions import ClientError

from .store import Caller, LeaseAnswer, SignIn, lease_grants, now_ms

DAY_MS = 24 * 60 * 60 * 1000
RETRIES = 20
# Cancellation reasons that mean another write got there first; anything else is a real fault.
_RACED = {"None", "ConditionalCheckFailed", "TransactionConflict"}


def _batch_key(seq: int) -> str:
    return f"BATCH#{seq:010d}"


def _code(error: ClientError) -> str:
    return error.response.get("Error", {}).get("Code", "")


class DynamoStore:
    def __init__(self, table, page_size: int = 50, clock=now_ms, days: int = 7) -> None:
        self.table = table
        # The resource's client: it serializes plain Python values itself, as the table does.
        self.client = table.meta.client
        self.page_size = page_size
        self.clock = clock
        self.days = days

    # Reads

    def _get(self, pk: str, sk: str) -> dict | None:
        return self.table.get_item(Key={"PK": pk, "SK": sk}, ConsistentRead=True).get("Item")

    def _live(self, item: dict | None) -> bool:
        return item is not None and self.clock() < int(item["ttl"]) * 1000

    def _meta(self, caller: Caller) -> dict:
        meta = self._get(f"ACCOUNT#{caller.account_id}", "META")
        if meta is None:
            raise RuntimeError(f"account {caller.account_id} has no META item")
        return meta

    # Writes

    def _transact(self, *actions: dict) -> bool:
        """Runs [actions] as one transaction; False when a condition failed or another write raced it."""
        try:
            self.client.transact_write_items(TransactItems=list(actions))
            return True
        except ClientError as e:
            if _code(e) == "TransactionConflictException":
                return False
            reasons = {r.get("Code", "") for r in e.response.get("CancellationReasons", [])}
            if _code(e) == "TransactionCanceledException" and reasons <= _RACED:
                return False
            raise

    def _put(self, item: dict, condition: str | None = None, values: dict | None = None) -> dict:
        put: dict = {"TableName": self.table.name, "Item": item}
        if condition:
            put["ConditionExpression"] = condition
        if values:
            put["ExpressionAttributeValues"] = values
        return {"Put": put}

    # Store

    def sign_in(
        self, email: str, device_id: str, name: str | None = None, platform: str | None = None
    ) -> SignIn:
        key = email.strip().lower()
        for _ in range(RETRIES):
            entry = self._get(f"EMAIL#{key}", "EMAIL")
            if self._live(entry):
                account_id, ttl = entry["accountId"], int(entry["ttl"])
                meta = self._get(f"ACCOUNT#{account_id}", "META")
                has_record = meta is not None and int(meta["seq"]) > 0
                break
            # No account, or an expired one: a fresh id, so nothing of the old one is ever read.
            account_id = str(uuid.uuid4())
            ttl = (self.clock() + self.days * DAY_MS) // 1000
            if entry is None:
                claim = self._put(
                    {"PK": f"EMAIL#{key}", "SK": "EMAIL", "accountId": account_id, "ttl": ttl},
                    "attribute_not_exists(PK)",
                )
            else:
                claim = self._put(
                    {"PK": f"EMAIL#{key}", "SK": "EMAIL", "accountId": account_id, "ttl": ttl},
                    "accountId = :old",
                    {":old": entry["accountId"]},
                )
            meta = self._put(
                {"PK": f"ACCOUNT#{account_id}", "SK": "META", "seq": 0, "leaseVersion": 0, "ttl": ttl}
            )
            if self._transact(claim, meta):
                has_record = False
                break
        else:
            raise RuntimeError(f"sign-in for {key} kept racing")
        token = secrets.token_urlsafe(32)
        self.table.put_item(
            Item={
                "PK": f"TOKEN#{token}",
                "SK": "TOKEN",
                "accountId": account_id,
                "deviceId": device_id,
                "email": key,
                "ttl": ttl,
            }
        )
        self.table.put_item(
            Item={
                "PK": f"ACCOUNT#{account_id}",
                "SK": f"DEVICE#{device_id}",
                "name": name,
                "platform": platform,
                "lastSeenAt": self.clock(),
                "ttl": ttl,
            }
        )
        return SignIn(token, account_id, key, has_record)

    def caller(self, token: str | None) -> Caller | None:
        if not token:
            return None
        item = self._get(f"TOKEN#{token}", "TOKEN")
        if not self._live(item):
            return None
        return Caller(item["accountId"], item["email"], item["deviceId"], token, int(item["ttl"]))

    def pull(self, caller: Caller, after: int) -> tuple[list[dict], bool]:
        start = max(after, 0)
        items = self.table.query(
            KeyConditionExpression=Key("PK").eq(f"ACCOUNT#{caller.account_id}")
            & Key("SK").between(_batch_key(start + 1), _batch_key(9_999_999_999)),
            ConsistentRead=True,
            Limit=self.page_size + 1,
        )["Items"]
        page = items[: self.page_size]
        batches = [{"seq": int(item["SK"].removeprefix("BATCH#")), "record": item["record"]} for item in page]
        return batches, len(items) > self.page_size

    def push(self, caller: Caller, record: str) -> tuple[int, list[str]]:
        pk = f"ACCOUNT#{caller.account_id}"
        for _ in range(RETRIES):
            old = int(self._meta(caller)["seq"])
            seq = old + 1
            bump = {
                "Update": {
                    "TableName": self.table.name,
                    "Key": {"PK": pk, "SK": "META"},
                    "UpdateExpression": "SET seq = :new",
                    "ConditionExpression": "seq = :old",
                    "ExpressionAttributeValues": {":new": seq, ":old": old},
                }
            }
            batch = self._put(
                {"PK": pk, "SK": _batch_key(seq), "record": record, "ttl": caller.expires},
                "attribute_not_exists(PK)",
            )
            if self._transact(bump, batch):
                break
        else:
            raise RuntimeError(f"push to {caller.account_id} kept racing")
        tokens = self.table.query(
            KeyConditionExpression=Key("PK").eq(pk) & Key("SK").begins_with("PUSH#"),
            ConsistentRead=True,
        )["Items"]
        devices = [item["SK"].removeprefix("PUSH#") for item in tokens]
        return seq, [d for d in devices if d != caller.device_id]

    def acquire_lease(self, caller: Caller, lease: dict, replacing: str | None) -> LeaseAnswer:
        for _ in range(RETRIES):
            meta = self._meta(caller)
            raw = meta.get("lease")
            held = (
                None
                if raw is None
                else {
                    "sessionUuid": raw["sessionUuid"],
                    "holder": raw["holder"],
                    "expiresAt": int(raw["expiresAt"]),
                }
            )
            if not lease_grants(held, lease, replacing, self.clock()):
                return LeaseAnswer(granted=False, held=held)
            version = int(meta["leaseVersion"])
            try:
                self.table.update_item(
                    Key={"PK": f"ACCOUNT#{caller.account_id}", "SK": "META"},
                    UpdateExpression="SET lease = :lease, leaseVersion = :next",
                    ConditionExpression="leaseVersion = :version",
                    ExpressionAttributeValues={":lease": lease, ":next": version + 1, ":version": version},
                )
                return LeaseAnswer(granted=True, held=None)
            except ClientError as e:
                if _code(e) != "ConditionalCheckFailedException":
                    raise
        raise RuntimeError(f"lease for {caller.account_id} kept racing")

    def release_lease(self, caller: Caller, session_uuid: str) -> bool:
        try:
            self.table.update_item(
                Key={"PK": f"ACCOUNT#{caller.account_id}", "SK": "META"},
                UpdateExpression="REMOVE lease SET leaseVersion = leaseVersion + :one",
                ConditionExpression="lease.sessionUuid = :uuid",
                ExpressionAttributeValues={":one": 1, ":uuid": session_uuid},
            )
            return True
        except ClientError as e:
            if _code(e) == "ConditionalCheckFailedException":
                return False
            raise

    def set_push_token(self, caller: Caller, token: str) -> None:
        self.table.put_item(
            Item={
                "PK": f"ACCOUNT#{caller.account_id}",
                "SK": f"PUSH#{caller.device_id}",
                "token": token,
                "ttl": caller.expires,
            }
        )

    def seen(self, caller: Caller) -> None:
        try:
            self.table.update_item(
                Key={"PK": f"ACCOUNT#{caller.account_id}", "SK": f"DEVICE#{caller.device_id}"},
                UpdateExpression="SET lastSeenAt = :now",
                ConditionExpression="attribute_exists(PK)",
                ExpressionAttributeValues={":now": self.clock()},
            )
        except ClientError as e:
            # A device signed in before the device list existed has no item to stamp.
            if _code(e) != "ConditionalCheckFailedException":
                raise

    def devices(self, caller: Caller) -> list[dict]:
        items = self.table.query(
            KeyConditionExpression=Key("PK").eq(f"ACCOUNT#{caller.account_id}")
            & Key("SK").begins_with("DEVICE#"),
            ConsistentRead=True,
        )["Items"]
        return [
            {
                "deviceId": item["SK"].removeprefix("DEVICE#"),
                "name": item.get("name"),
                "platform": item.get("platform"),
                "lastSeenAt": int(item["lastSeenAt"]),
            }
            for item in items
        ]

    def sign_out(self, caller: Caller) -> None:
        self.table.delete_item(Key={"PK": f"TOKEN#{caller.token}", "SK": "TOKEN"})
        self.table.delete_item(Key={"PK": f"ACCOUNT#{caller.account_id}", "SK": f"PUSH#{caller.device_id}"})
        self.table.delete_item(Key={"PK": f"ACCOUNT#{caller.account_id}", "SK": f"DEVICE#{caller.device_id}"})
