import { useEffect, useRef, useState } from "react";
import {
  Check,
  Plus,
  SendHorizonal,
  ShieldCheck,
  Trash2,
  UserRound,
  Wrench,
  X
} from "lucide-react";

import BenLogo from "../components/BenLogo";
import Button from "../components/ui/Button";
import PageHeader from "../components/ui/PageHeader";
import Textarea from "../components/ui/Textarea";
import {
  cancelConversationAction,
  confirmConversationAction,
  createConversation,
  deleteConversation,
  getConversation,
  listConversations,
  sendConversationMessage
} from "../services/assistant";
import { cn } from "../utils/format";

const STORAGE_KEY = "taskflow.ben.activeConversation";

const SUGGESTIONS = [
  "What's overdue?",
  "List my projects",
  "Show all outstanding tasks",
  "Give me a dashboard summary"
];

function normalizeDetail(detail) {
  const pendingAction = detail?.pendingAction
    ? {
        ...detail.pendingAction,
        details: Array.isArray(detail.pendingAction.details)
          ? detail.pendingAction.details
          : []
      }
    : null;
  return {
    ...detail,
    messages: Array.isArray(detail?.messages) ? detail.messages : [],
    pendingAction
  };
}

function readStoredConversation() {
  try {
    return window.localStorage.getItem(STORAGE_KEY);
  } catch {
    return null;
  }
}

function storeConversation(id) {
  try {
    if (id) {
      window.localStorage.setItem(STORAGE_KEY, id);
    } else {
      window.localStorage.removeItem(STORAGE_KEY);
    }
  } catch {
    // Storage can be unavailable in private browsing; the server still owns history.
  }
}

export default function AssistantPage() {
  const [conversations, setConversations] = useState([]);
  const [conversation, setConversation] = useState(null);
  const [loadingConversations, setLoadingConversations] = useState(true);
  const [loadingConversation, setLoadingConversation] = useState(false);
  const [input, setInput] = useState("");
  const [optimisticUser, setOptimisticUser] = useState("");
  const [sending, setSending] = useState(false);
  const [error, setError] = useState("");
  const scrollRef = useRef(null);
  const mountedRef = useRef(true);

  const messages = conversation?.messages || [];
  const pending = conversation?.pendingAction || null;

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  useEffect(() => {
    const node = scrollRef.current;
    if (node) {
      node.scrollTop = node.scrollHeight;
    }
  }, [messages, pending, sending, optimisticUser]);

  useEffect(() => {
    let cancelled = false;

    async function bootstrap() {
      setLoadingConversations(true);
      try {
        const items = await listConversations();
        if (cancelled || !mountedRef.current) return;
        const list = Array.isArray(items) ? items : [];
        setConversations(list);

        const stored = readStoredConversation();
        const initial = list.find((item) => item.id === stored) || list[0] || null;
        if (initial) {
          setLoadingConversation(true);
          try {
            const detail = normalizeDetail(await getConversation(initial.id));
            if (cancelled || !mountedRef.current) return;
            setConversation(detail);
            storeConversation(detail.id);
          } catch (requestError) {
            if (!cancelled && mountedRef.current) {
              setError(requestError.message);
            }
          } finally {
            if (!cancelled && mountedRef.current) {
              setLoadingConversation(false);
            }
          }
        }
      } catch (requestError) {
        if (!cancelled && mountedRef.current) {
          setError(requestError.message);
        }
      } finally {
        if (!cancelled && mountedRef.current) {
          setLoadingConversations(false);
        }
      }
    }

    bootstrap();
    return () => {
      cancelled = true;
    };
  }, []);

  function applyDetail(detail) {
    const normalized = normalizeDetail(detail);
    setConversation(normalized);
    storeConversation(normalized.id);
    setConversations((current) => {
      const summary = {
        id: normalized.id,
        title: normalized.title,
        createdAt: normalized.createdAt,
        updatedAt: normalized.updatedAt
      };
      return [summary, ...current.filter((item) => item.id !== normalized.id)];
    });
  }

  async function selectConversation(id) {
    if (sending || loadingConversation || id === conversation?.id) return;
    setError("");
    setLoadingConversation(true);
    try {
      const detail = normalizeDetail(await getConversation(id));
      if (!mountedRef.current) return;
      applyDetail(detail);
    } catch (requestError) {
      if (mountedRef.current) {
        setError(requestError.message);
      }
    } finally {
      if (mountedRef.current) {
        setLoadingConversation(false);
      }
    }
  }

  function startNewChat() {
    if (sending) return;
    setError("");
    setConversation(null);
    setInput("");
    setOptimisticUser("");
    storeConversation(null);
  }

  async function send(text) {
    const content = (text ?? input).trim();
    if (!content || sending || pending) return;

    setInput("");
    setError("");
    setOptimisticUser(content);
    setSending(true);

    let active = conversation;
    try {
      if (!active) {
        active = normalizeDetail(await createConversation());
      }
      const detail = normalizeDetail(
        await sendConversationMessage(active.id, content)
      );
      if (!mountedRef.current) return;
      applyDetail(detail);
    } catch (requestError) {
      if (!mountedRef.current) return;
      setError(requestError.message);
      if (active?.id) {
        try {
          const detail = normalizeDetail(await getConversation(active.id));
          if (mountedRef.current) {
            applyDetail(detail);
          }
        } catch {
          // Keep the error visible; the next refresh will restore server state.
        }
      }
    } finally {
      if (mountedRef.current) {
        setOptimisticUser("");
        setSending(false);
      }
    }
  }

  async function approve() {
    if (!conversation || !pending || sending) return;
    setSending(true);
    setError("");
    try {
      const detail = normalizeDetail(
        await confirmConversationAction(conversation.id, pending.id)
      );
      if (mountedRef.current) {
        applyDetail(detail);
      }
    } catch (requestError) {
      if (mountedRef.current) {
        setError(requestError.message);
      }
    } finally {
      if (mountedRef.current) {
        setSending(false);
      }
    }
  }

  async function cancel() {
    if (!conversation || !pending || sending) return;
    setSending(true);
    setError("");
    try {
      const detail = normalizeDetail(
        await cancelConversationAction(conversation.id, pending.id)
      );
      if (mountedRef.current) {
        applyDetail(detail);
      }
    } catch (requestError) {
      if (mountedRef.current) {
        setError(requestError.message);
      }
    } finally {
      if (mountedRef.current) {
        setSending(false);
      }
    }
  }

  async function removeConversation(id, event) {
    event?.stopPropagation();
    if (sending) return;
    setError("");
    try {
      await deleteConversation(id);
      if (!mountedRef.current) return;
      const remaining = conversations.filter((item) => item.id !== id);
      setConversations(remaining);
      if (conversation?.id === id) {
        setConversation(null);
        storeConversation(null);
        if (remaining[0]) {
          await selectConversationAfterDelete(remaining[0].id);
        }
      }
    } catch (requestError) {
      if (mountedRef.current) {
        setError(requestError.message);
      }
    }
  }

  async function selectConversationAfterDelete(id) {
    setLoadingConversation(true);
    try {
      const detail = normalizeDetail(await getConversation(id));
      if (!mountedRef.current) return;
      applyDetail(detail);
    } catch (requestError) {
      if (mountedRef.current) {
        setError(requestError.message);
      }
    } finally {
      if (mountedRef.current) {
        setLoadingConversation(false);
      }
    }
  }

  function handleKeyDown(event) {
    if (event.key === "Enter" && !event.shiftKey) {
      event.preventDefault();
      send();
    }
  }

  const showEmptyState =
    !loadingConversations &&
    !loadingConversation &&
    messages.length === 0 &&
    !optimisticUser;

  return (
    <div className="space-y-6">
      <PageHeader
        title="Ben"
        description="Ben is TaskFlow's agentic assistant. Ask about your projects, tasks, members or comments, or ask for a change. Every change is proposed first and waits for your approval."
        actions={
          <div className="flex items-center gap-2 rounded-lg border border-line bg-surface px-3 py-2 text-xs font-medium text-muted">
            <ShieldCheck className="h-4 w-4 text-success" aria-hidden="true" />
            MCP tools · approval required for changes
          </div>
        }
      />

      <div className="grid gap-4 lg:grid-cols-[15rem_minmax(0,1fr)]">
        <aside
          aria-label="Conversation history"
          className="flex max-h-[22rem] flex-col overflow-hidden rounded-card border border-line bg-surface shadow-card lg:max-h-[40rem]"
        >
          <div className="flex items-center justify-between gap-2 border-b border-line px-3 py-3">
            <span className="text-sm font-semibold text-ink">Conversations</span>
            <Button
              size="sm"
              variant="secondary"
              onClick={startNewChat}
              disabled={sending}
              aria-label="New chat"
            >
              <Plus className="h-3.5 w-3.5" aria-hidden="true" />
              New chat
            </Button>
          </div>
          <div className="flex-1 overflow-y-auto p-2">
            {loadingConversations ? (
              <p className="px-2 py-3 text-xs text-muted">Loading conversations…</p>
            ) : conversations.length === 0 ? (
              <p className="px-2 py-3 text-xs text-muted">
                No conversations yet. Start chatting with Ben and it will be saved here.
              </p>
            ) : (
              <ul className="space-y-1">
                {conversations.map((item) => {
                  const active = item.id === conversation?.id;
                  return (
                    <li key={item.id} className="flex items-center gap-1">
                      <button
                        type="button"
                        onClick={() => selectConversation(item.id)}
                        aria-current={active ? "true" : undefined}
                        className={cn(
                          "min-w-0 flex-1 truncate rounded-lg px-2.5 py-2 text-left text-xs font-medium transition-colors",
                          active
                            ? "bg-brand-soft/70 text-brand"
                            : "text-muted hover:bg-surface-muted hover:text-ink"
                        )}
                        title={item.title}
                      >
                        {item.title || "New chat"}
                      </button>
                      <button
                        type="button"
                        onClick={(event) => removeConversation(item.id, event)}
                        disabled={sending}
                        aria-label={`Delete conversation ${item.title || "New chat"}`}
                        title="Delete conversation"
                        className="rounded-md p-1.5 text-muted transition-colors hover:bg-danger/10 hover:text-danger disabled:opacity-50"
                      >
                        <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                      </button>
                    </li>
                  );
                })}
              </ul>
            )}
          </div>
        </aside>

        <section
          className="flex min-h-[34rem] flex-col overflow-hidden rounded-card border border-line bg-surface shadow-card"
          aria-label="Ben chat"
        >
          <div className="flex items-center gap-3 border-b border-line px-4 py-3 sm:px-6">
            <BenLogo className="h-9 w-9" />
            <div className="min-w-0">
              <p className="text-sm font-semibold text-ink">Ben</p>
              <p className="truncate text-xs text-muted">
                {conversation?.title && messages.length > 0
                  ? conversation.title
                  : "TaskFlow agentic assistant"}
              </p>
            </div>
          </div>

          <div
            ref={scrollRef}
            className="flex-1 space-y-4 overflow-y-auto px-4 py-5 sm:px-6"
            aria-live="polite"
          >
            {loadingConversation ? (
              <p className="py-6 text-center text-sm text-muted" role="status">
                Loading conversation…
              </p>
            ) : null}

            {showEmptyState ? (
              <div className="flex flex-col items-center justify-center py-10 text-center">
                <BenLogo className="mb-3 h-14 w-14" />
                <h2 className="text-base font-semibold text-ink">How can I help?</h2>
                <p className="mt-1 max-w-md text-sm text-muted">
                  I'm Ben. I can look up projects, tasks, members, comments and deadlines, then
                  propose changes like creating a project, deleting a task or adding a comment. I
                  only see what you can see in TaskFlow.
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

            {optimisticUser ? (
              <MessageRow
                message={{ id: "optimistic-user", role: "user", content: optimisticUser }}
              />
            ) : null}

            {pending ? (
              <ConfirmCard action={pending} busy={sending} onApprove={approve} onCancel={cancel} />
            ) : null}

            {sending && !optimisticUser ? (
              <div className="flex items-start gap-3" role="status" aria-label="Ben is thinking">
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
                aria-label="Message Ben"
                placeholder={
                  pending
                    ? "Approve or cancel the proposed change first…"
                    : "Ask Ben about your projects or tasks…"
                }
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
              Ben uses its MCP tools with your TaskFlow permissions. Proposed changes only run
              after you approve them.
            </p>
          </form>
        </section>
      </div>
    </div>
  );
}

function AssistantAvatar() {
  return <BenLogo className="h-8 w-8" />;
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
      className={cn(
        "ml-11 max-w-[85%] rounded-card border p-4",
        action.destructive
          ? "border-danger/40 bg-danger/10"
          : "border-warning/40 bg-warning/10"
      )}
    >
      <div className="flex items-start gap-2">
        <ShieldCheck
          className={cn(
            "mt-0.5 h-4 w-4 shrink-0",
            action.destructive ? "text-danger" : "text-warning"
          )}
          aria-hidden="true"
        />
        <div>
          <p className="text-sm font-semibold text-ink">
            {action.title}
            {action.destructive ? " · destructive" : ""}
          </p>
          <p className="mt-1 text-sm text-muted">{action.summary}</p>
          {Array.isArray(action.details) && action.details.length > 0 ? (
            <ul
              aria-label="Affected items and changes"
              className="mt-2 max-h-56 space-y-1 overflow-y-auto rounded-lg border border-line/70 bg-surface/70 p-2 text-xs text-muted"
            >
              {action.details.map((detail, index) => (
                <li key={index} className="break-words">
                  {detail}
                </li>
              ))}
            </ul>
          ) : null}
          {action.destructive ? (
            <p className="mt-1 text-xs font-medium text-danger">
              This action permanently removes data and cannot be undone.
            </p>
          ) : null}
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
