#!/usr/bin/env bash
# Puts the provider's key into the cluster as a Secret, from the environment of this shell. The
# key is in no file and on no command line: printf is part of the shell, so the key does not show
# in the list of processes, and kubectl reads the Secret from its standard input.
# usage: bash deploy/k8s/secret.sh            (OPENAI_API_KEY must be set in this shell)
# A second run replaces the Secret: that is how the key is changed.
: "${OPENAI_API_KEY:?set OPENAI_API_KEY in this shell first}"
secret() {
  # In base64, under "data": a value may then hold a quote, a backslash or a newline.
  printf 'apiVersion: v1\nkind: Secret\nmetadata:\n  name: assistant-secrets\n  namespace: nimbus\ntype: Opaque\ndata:\n  OPENAI_API_KEY: %s\n' \
    "$(printf '%s' "$OPENAI_API_KEY" | base64 | tr -d '\n')"
  # Two more that the image holds as laptop defaults. Set them in this shell for any other database.
  [ -z "$SPRING_DATASOURCE_PASSWORD" ] || printf '  SPRING_DATASOURCE_PASSWORD: %s\n' "$(printf '%s' "$SPRING_DATASOURCE_PASSWORD" | base64 | tr -d '\n')"
  [ -z "$NIMBUS_CREDITDESK_SECRET" ] || printf '  NIMBUS_CREDITDESK_SECRET: %s\n' "$(printf '%s' "$NIMBUS_CREDITDESK_SECRET" | base64 | tr -d '\n')"
}
# Not "kubectl apply": apply keeps a copy of what it was given in an annotation on the object,
# and for this Secret that copy would hold the key in plain text.
if kubectl get secret assistant-secrets -n nimbus > /dev/null 2>&1; then
  secret | kubectl replace -f -
else
  secret | kubectl create -f -
fi
