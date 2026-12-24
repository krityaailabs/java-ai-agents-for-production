# MCP server starter

A Spring Boot project to copy when a team needs an MCP server: two example tools, and
everything around them that a server needs before a second team depends on it. It comes from
section 12 of *Java AI Agents for Production: Spring AI, MCP & Spring Boot*, and it stands alone: its parent is
Spring Boot, not the course's platform.

Stack: Java 21, Spring Boot 4.2.0, Spring AI 2.1.0. The server speaks the revision 2026-07-28 of
MCP over HTTP at `POST /mcp`, and the same over standard input and output.

## Run it

Copy this folder, and add a Maven Wrapper or use your own Maven.

```
mvn -q verify
mvn -q spring-boot:run
```

In a second terminal, from this folder:

```
java Wire.java tools/list
MCP_USER=ada java Wire.java tools/call openOrders
MCP_USER=ada java Wire.java tools/call order orderId=A-1001
MCP_USER=ada java Wire.java tools/call order orderId=B-2001
```

`Wire.java` is one file with no dependencies. It sends one request and prints everything that
crosses the wire.

## What is in it, and why

| File | What it is for |
|---|---|
| `OrderTools.java` | Two tools with `@McpTool`: a description for a model, hints that say they only read, a schema for the result. **Replace them with yours.** |
| `Orders.java` | The backend the tools speak for, as a stub. **Replace it** with a client of your system, with a time limit |
| `Caller.java` | Who a request is for. It is read from the request's `_meta`, never from an argument, because a model writes the arguments |
| `Refusal.java` | A tool says no, in a sentence written for a model |
| `guarded(...)` in `OrderTools` | Whatever else goes wrong is logged here, and the caller gets one fixed sentence with nothing of ours in it |
| `application.properties` | The protocol named; the time a client may keep the list; time limits towards the backend |
| `application-stdio.properties`, `EndsWithItsHost.java` | The same server as a child process: nothing but the protocol on standard output, and no server left behind when its host dies |
| `contract/`, `ContractTest.java` | The list of tools and example calls with their answers, as two files. The test proves that the server does what they say |
| `Wire.java` | A client by hand, to see what a host sees |

## Before a second team depends on it

- [ ] Every tool has a description that a person from another team understood without asking you.
- [ ] Every tool says in its hints whether it only reads. A tool that changes something is not here until you have decided who may call it and who approves.
- [ ] No tool has an argument that says whose data is meant. That is in `_meta`, under one name that every host knows.
- [ ] Each failure was tried, and what the caller received was read: a refusal, an unknown tool, a backend that is down, a backend that does not answer.
- [ ] The backend client has a connect and a read time limit.
- [ ] `contract/tools-list.json` and `contract/calls.json` are committed, and the hosts' teams have them. A change to either goes through a review that those teams see.
- [ ] The sentence in `OrderTools.UNAVAILABLE` is in the contract: hosts tell "cannot" from "no" by it.
- [ ] `spring.ai.mcp.server.protocol` is written out, and you know which revision each of your hosts speaks.
- [ ] Nothing in this server checks who is calling. Until it does, it runs where only your own hosts can reach it.

## Changing the contract

```
mvn -q test -Dtest=ContractTest -Dcontract.write=true
git diff contract/
```

The first command rewrites the two files from what the server does now. The second shows what
every host will meet. To add an example, add its request to `calls.json` with an empty result
and run the first command.
