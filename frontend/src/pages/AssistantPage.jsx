import { useEffect, useRef, useState } from "react";
import {
  Bot,
  Check,
  SendHorizonal,
  ShieldCheck,
  Sparkles,
  UserRound,
  Wrench,
  X
} from "lucide-react";

import Button from "../components/ui/Button";
import PageHeader from "../components/ui/PageHeader";
import Textarea from "../components/ui/Textarea";
import { sendAssistantMessage } from "../services/assistant";
import { cn } from "../utils/format";

const SUGGESTIONS = [
  "What's overdue?",
  "List my projects",
  "Show my tasks",
  "Give me a dashboard summary"
];

let idCounter = 0;
function nextId() {
  idCounter += 1;
  return `m-${idCounter}`;
}

function toApiMessages(messages) {
  return messages
    .filter((message) => message.content && message.content.trim())
    .map(({ role, content }) => ({ role, content }));
}

export default function AssistantPage() {
  const [messages, setMessages] = useState([]);
  const [pending, setPending] = useState(null);
  const [input, setInput] = useState("");
  const [sending, setSending] = useState(false);
  const [error, setError] = useState("");
  const scrollRef = useRef(null);

  useEffect(() => {
    const node = scrollRef.current;
    if (node) {
      node.scrollTop = node.scrollHeight;
    }
  }, [messages, pending, sending]);

  async function send(text) {
    const content = (text ?? input).trim();
    if (!content || sending || pending) return;

    const userMessage = { id: nextId(), role: "user", content };
    const nextMessages = [...messages, userMessage];

    setMessages(nextMessages);
    setInput("");
    setError("");
    setSending(true);

    try {
      const result = await sendAssistantMessage({
        messages: toApiMessages(nextMessages)
      });
      applyResult(result);
    } catch (requestError) {
      setError(requestError.message);
    } finally {
      setSending(false);
    }
  }

  async function approve() {
    if (!pending || sending) return;
    setSending(true);
    setError("");
    try {
      const result = await sendAssistantMessage({
        messages: toApiMessages(messages),
        confirm: { tool: pending.tool, args: pending.args }
      });
      setPending(null);
      applyResult(result);
    } catch (requestError) {
      setError(requestError.message);
    } finally {
      setSending(false);
    }
  }

  function cancel() {
    if (sending) return;
    setPending(null);
    setError("");
    setMessages((current) => [
      ...current,
      {
        id: nextId(),
        role: "assistant",
        content: "Cancelled — nothing was changed in TaskFlow."
      }
    ]);
  }

  function applyResult(result) {
    const reply = result.reply?.trim();
    if (reply || result.tools?.length) {
      setMessages((current) => [
        ...current,
        {
          id: nextId(),
          role: "assistant",
          content: reply || "Here is what I found.",
          tools: result.tools
        }
      ]);
    }
    setPending(result.pendingAction || null);
  }

  function handleKeyDown(event) {
    if (event.key === "Enter" && !event.shiftKey) {
      event.preventDefault();
      send();
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Copilot"
        description="Ask about your projects and tasks, or ask it to make changes. Every change is proposed first and waits for your approval."
        actions={
          <div className="flex items-center gap-2 rounded-lg border border-line bg-surface px-3 py-2 text-xs font-medium text-muted">
            <ShieldCheck className="h-4 w-4 text-success" aria-hidden="true" />
            MCP tools · approval required for changes
          </div>
        }
      />

      <section
        className="flex min-h-[34rem] flex-col overflow-hidden rounded-card border border-line bg-surface shadow-card"
        aria-label="Copilot chat"
      >
        <div
          ref={scrollRef}
          className="flex-1 space-y-4 overflow-y-auto px-4 py-5 sm:px-6"
          aria-live="polite"
        >
          {messages.length === 0 ? (
            <div className="flex flex-col items-center justify-center py-10 text-center">
              <span className="mb-3 flex h-12 w-12 items-center justify-center rounded-full bg-brand-soft/70 text-brand">
                <Sparkles className="h-5 w-5" aria-hidden="true" />
              </span>
              <h2 className="text-base font-semibold text-ink">How can I help?</h2>
              <p className="mt-1 max-w-md text-sm text-muted">
                I can look up projects, tasks and deadlines, then propose changes like creating
                a task or moving one to completed. I only see what you can see in TaskFlow.
              </p>
              <div className="mt-5 flex flex-wrap justify-center gap-2">
                {SUGGESTIONS.map((suggestion) => (
                  <button
                    key={suggestion}
                    type="button"
                    onClick={() => send(suggestion)}
                    className="rounded-full border border-line bg-surface px-3 py-1.5 text-xs font-medium text-muted transition-colors hover:border-brand/40 hover:bg-brand-soft/40 hover:text-brand"
                  >
                    {suggestion}
                  </button>
                ))}
              </div>
            </div>
          ) : null}

          {messages.map((message) => (
            <MessageRow key={message.id} message={message} />
          ))}

          {pending ? (
            <ConfirmCard action={pending} busy={sending} onApprove={approve} onCancel={cancel} />
          ) : null}

          {sending ? (
            <div className="flex items-start gap-3" role="status" aria-label="Copilot is thinking">
              <AssistantAvatar />
              <div className="flex items-center gap-1.5 rounded-2xl rounded-tl-sm border border-line bg-surface-muted/60 px-4 py-3">
                <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-muted [animation-delay:-0.3s]" />
                <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-muted [animation-delay:-0.15s]" />
                <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-muted" />
              </div>
            </div>
          ) : null}
        </div>

        {error ? (
          <div
            role="alert"
            className="mx-4 mb-3 flex items-start gap-2 rounded-lg border border-danger/30 bg-danger/10 px-3 py-2 text-sm text-danger sm:mx-6"
          >
            <X className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span>{error}</span>
          </div>
        ) : null}

        <form
          onSubmit={(event) => {
            event.preventDefault();
            send();
          }}
          className="border-t border-line bg-surface-muted/30 p-3 sm:p-4"
        >
          <div className="flex items-end gap-2">
            <Textarea
              aria-label="Message Copilot"
              placeholder={pending ? "Approve or cancel the proposed change first…" : "Ask about your projects or tasks…"}
              value={input}
              onChange={(event) => setInput(event.target.value)}
              onKeyDown={handleKeyDown}
              rows={1}
              disabled={Boolean(pending)}
              wrapperClassName="flex-1"
              className="max-h-40 min-h-[2.75rem] resize-none"
            />
            <Button
              type="submit"
              size="lg"
              loading={sending}
              disabled={!input.trim() || sending || Boolean(pending)}
              aria-label="Send message"
              className="h-11 w-11 shrink-0 px-0"
            >
              {sending ? null : <SendHorizonal className="h-4 w-4" aria-hidden="true" />}
            </Button>
          </div>
          <p className="mt-2 text-xs text-muted">
            Copilot uses its MCP tools with your TaskFlow permissions. Proposed changes only run
            after you approve them.
          </p>
        </form>
      </section>
    </div>
  );
}

function AssistantAvatar() {
  return (
    <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-brand-soft/70 text-brand">
      <Bot className="h-4 w-4" aria-hidden="true" />
    </span>
  );
}

function MessageRow({ message }) {
  const isUser = message.role === "user";

  if (isUser) {
    return (
      <div className="flex items-start justify-end gap-3">
        <div className="max-w-[85%] whitespace-pre-wrap rounded-2xl rounded-tr-sm bg-brand px-4 py-2.5 text-sm leading-relaxed text-brand-contrast">
          {message.content}
        </div>
        <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-surface-muted text-muted">
          <UserRound className="h-4 w-4" aria-hidden="true" />
        </span>
      </div>
    );
  }

  return (
    <div className="flex items-start gap-3">
      <AssistantAvatar />
      <div className="min-w-0 max-w-[85%]">
        <div className="rounded-2xl rounded-tl-sm border border-line bg-surface-muted/50 px-4 py-3 text-ink">
          <MessageBody text={message.content} />
        </div>
        <ToolTrace tools={message.tools} />
      </div>
    </div>
  );
}

function ToolTrace({ tools }) {
  if (!tools?.length) return null;

  return (
    <div className="mt-2 flex flex-wrap gap-1.5">
      {tools.map((entry, index) => (
        <span
          key={`${entry.tool}-${index}`}
          title={entry.resultPreview || entry.tool}
          className={cn(
            "inline-flex items-center gap-1 rounded-full border px-2 py-0.5 text-[11px] font-medium",
            entry.ok
              ? "border-line bg-surface text-muted"
              : "border-danger/30 bg-danger/10 text-danger"
          )}
        >
          <Wrench className="h-3 w-3" aria-hidden="true" />
          {entry.tool.replace(/^taskflow_/, "")}
        </span>
      ))}
    </div>
  );
}

function ConfirmCard({ action, busy, onApprove, onCancel }) {
  return (
    <div
      role="group"
      aria-label="Proposed change"
      className="ml-11 max-w-[85%] rounded-card border border-warning/40 bg-warning/10 p-4"
    >
      <div className="flex items-start gap-2">
        <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-warning" aria-hidden="true" />
        <div>
          <p className="text-sm font-semibold text-ink">{action.title}</p>
          <p className="mt-1 text-sm text-muted">{action.summary}</p>
        </div>
      </div>
      <div className="mt-3 flex flex-wrap items-center gap-2">
        <Button size="sm" onClick={onApprove} loading={busy} disabled={busy}>
          <Check className="h-3.5 w-3.5" aria-hidden="true" />
          Approve
        </Button>
        <Button size="sm" variant="secondary" onClick={onCancel} disabled={busy}>
          Cancel
        </Button>
        <span className="text-xs text-muted">Nothing changes until you approve.</span>
      </div>
    </div>
  );
}

function MessageBody({ text }) {
  const segments = splitCodeBlocks(text);

  return (
    <div className="space-y-2 text-sm leading-relaxed">
      {segments.map((segment, index) =>
        segment.type === "code" ? (
          <pre
            key={index}
            className="overflow-x-auto rounded-lg border border-line bg-surface p-3 text-xs leading-relaxed"
          >
            <code>{segment.value}</code>
          </pre>
        ) : (
          <MarkdownText key={index} text={segment.value} />
        )
      )}
    </div>
  );
}

function splitCodeBlocks(text) {
  const segments = [];
  const fence = /```[a-zA-Z0-9_-]*\n?([\s\S]*?)```/g;
  let lastIndex = 0;
  let match;

  while ((match = fence.exec(text)) !== null) {
    if (match.index > lastIndex) {
      segments.push({ type: "text", value: text.slice(lastIndex, match.index) });
    }
    segments.push({ type: "code", value: (match[1] || "").trimEnd() });
    lastIndex = fence.lastIndex;
  }

  if (lastIndex < text.length) {
    segments.push({ type: "text", value: text.slice(lastIndex) });
  }

  return segments.length ? segments : [{ type: "text", value: text }];
}

function MarkdownText({ text }) {
  const lines = text.split("\n").filter((line) => line.trim().length > 0);

  return (
    <>
      {lines.map((line, index) => {
        const bullet = /^\s*[-*]\s+(.*)$/.exec(line);
        const numbered = /^\s*\d+\.\s+(.*)$/.exec(line);

        if (bullet || numbered) {
          return (
            <div key={index} className="flex gap-2 pl-1">
              <span className="mt-[0.45rem] h-1.5 w-1.5 shrink-0 rounded-full bg-brand" aria-hidden="true" />
              <span>{renderInline((bullet || numbered)[1])}</span>
            </div>
          );
        }

        return <p key={index}>{renderInline(line)}</p>;
      })}
    </>
  );
}

function renderInline(text) {
  const parts = text.split(/(\*\*[^*]+\*\*|`[^`]+`)/g);
  return parts.map((part, index) => {
    if (part.startsWith("**") && part.endsWith("**") && part.length > 4) {
      return (
        <strong key={index} className="font-semibold text-ink">
          {part.slice(2, -2)}
        </strong>
      );
    }
    if (part.startsWith("`") && part.endsWith("`") && part.length > 2) {
      return (
        <code key={index} className="rounded bg-surface-muted px-1 py-0.5 text-xs">
          {part.slice(1, -1)}
        </code>
      );
    }
    return <span key={index}>{part}</span>;
  });
}
