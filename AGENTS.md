# AGENTS.md

Instructions for AI coding agents, and people who use one.

## Diagrams

A change that alters what a diagram shows updates it in the same pull request. Take what it says from the code, not from the old diagram.

| Diagram | Update it when |
|---|---|
| `docs/ARCHITECTURE.md`, the layers (text) | a module, layer or link comes, goes or changes what it uses |

Find the Mermaid diagrams with
`` git grep -l '```mermaid' -- '*.md' ``.

Then render each page that changed and look at the pictures: no error, no text cut off or crossed by a line, readable at
the width of a phone (390 pixels).

```
npx -y @mermaid-js/mermaid-cli -e png -s 2 -i <page>.md -o /tmp/out.md
```

The sniffer's own diagrams, what the FPGA, the firmware and the PC do, are in the Proxmark3 repository.
