#!/usr/bin/env bash
# Section 22: one credit, written the way the credit desk writes it after an adviser said yes: a token
# for the desk's client, then one call of the tool applyCredit on the tools server, with the customer,
# the approver and a reference beside the arguments. The tools server then writes to billing, with a
# token of its own. Run it from the root of the repository, with the authorization server, the tools
# server and billing running.
# Nothing here logs in as an adviser: the approver's name below is typed. The desk's client secret is
# enough, which is threat T21 of the register, and it is open.
#   bash labs/s22/apply.sh <customer> <bill> <charge code> <amount> <reference>
#   bash labs/s22/apply.sh 1042 90311 ROAM 399 s22-lab-1
CUSTOMER=${1:?usage: apply.sh <customer> <bill> <charge code> <amount> <reference>}
BILL=$2 CODE=$3 AMOUNT=$4 REF=$5
TOKEN=$(nimbus-tools/token.sh credit-desk credits:apply)
curl -s localhost:8085/mcp -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" -H "MCP-Protocol-Version: 2026-07-28" \
  -H "Mcp-Method: tools/call" -H "Mcp-Name: applyCredit" \
  -d '{"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "applyCredit",
       "arguments": {"billId": '"$BILL"', "chargeCode": "'"$CODE"'", "amount": '"$AMOUNT"', "reason": "Approved by an adviser."},
       "_meta": {"mobile.nimbus/customerId": '"$CUSTOMER"', "mobile.nimbus/approvedBy": "asha.k",
                 "mobile.nimbus/reference": "'"$REF"'", "io.modelcontextprotocol/protocolVersion": "2026-07-28",
                 "io.modelcontextprotocol/clientCapabilities": {},
                 "io.modelcontextprotocol/clientInfo": {"name": "lab-desk", "version": "0.1.0"}}}}'
echo
