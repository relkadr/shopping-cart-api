'use strict';

// Demonstration UI for the Shopping Cart API. The backend is the source of truth: the page only
// displays what the API returns and refreshes after every change. All user-controlled values are
// rendered with textContent, never innerHTML.

const API = {
  items: '/api/cart/items',
  events: '/api/events',
};
const EVENT_PAGE_SIZE = 100;

const cad = new Intl.NumberFormat('en-CA', { style: 'currency', currency: 'CAD' });

// Events are append-only, so the page keeps what it has already read and, like a downstream
// consumer, only asks for events after the last ID it has seen.
const state = {
  items: [],
  events: [],
  lastEventId: 0,
};

const $ = (id) => document.getElementById(id);

// ---------- API helpers ----------

class ApiError extends Error {
  constructor(status, message, fieldErrors) {
    super(message);
    this.status = status;
    this.fieldErrors = fieldErrors || {};
  }
}

/** Calls the API and turns non-2xx responses into an ApiError built from the ProblemDetail body. */
async function request(url, options = {}) {
  let response;
  try {
    response = await fetch(url, { headers: { Accept: 'application/json' }, ...options });
  } catch {
    throw new ApiError(0, 'Cannot reach the server. Is the application running?');
  }
  if (response.ok) {
    return response.status === 204 ? null : response.json();
  }

  let problem = {};
  try {
    problem = await response.json();
  } catch {
    // Not a JSON body; fall back to a generic message below.
  }
  const message = problem.detail || problem.title || `Request failed (HTTP ${response.status})`;
  throw new ApiError(response.status, message, problem.errors);
}

// ---------- Money (display only) ----------

/** Converts a price returned by the API (scale 2) to integer cents for exact arithmetic. */
function toCents(price) {
  return BigInt(Math.round(Number(price) * 100));
}

/** Formats integer cents (BigInt) as CAD without going through floating point. */
function formatCents(cents) {
  const negative = cents < 0n;
  const abs = negative ? -cents : cents;
  const decimal = `${negative ? '-' : ''}${abs / 100n}.${String(abs % 100n).padStart(2, '0')}`;
  return cad.format(decimal);
}

const formatPrice = (price) => formatCents(toCents(price));
const subtotalCents = (item) => toCents(item.price) * BigInt(item.quantity);

// ---------- Rendering ----------

/** Creates an element with optional class and text; text is always set via textContent. */
function el(tag, { className, text, title } = {}, children = []) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = String(text);
  if (title) node.title = title;
  children.forEach((child) => node.append(child));
  return node;
}

// A single full-width table row for empty / loading / error messages
function placeholderRow(columns, message, isError = false) {
  const td = el('td', { className: isError ? 'placeholder error' : 'placeholder', text: message });
  td.colSpan = columns;
  return el('tr', {}, [td]);
}

// Draws the cart table, total and summary cards from state.items
function renderCart() {
  const body = $('cart-body');
  body.replaceChildren();

  if (state.items.length === 0) {
    body.append(placeholderRow(6, 'Your cart is empty. Add a product to get started.'));
  }
  for (const item of state.items) {
    const removeButton = el('button', { className: 'button button-remove', text: 'Remove' });
    removeButton.type = 'button';
    removeButton.setAttribute('aria-label', `Remove ${item.name}`);
    removeButton.addEventListener('click', () => removeItem(item, removeButton));

    body.append(el('tr', {}, [
      el('td', { className: 'wrap', text: item.productId }),
      el('td', { className: 'wrap', text: item.name }),
      el('td', { className: 'num', text: item.quantity.toLocaleString('en-CA') }),
      el('td', { className: 'num', text: formatPrice(item.price) }),
      el('td', { className: 'num', text: formatCents(subtotalCents(item)) }),
      el('td', { className: 'num' }, [removeButton]),
    ]));
  }

  const totalCents = state.items.reduce((sum, item) => sum + subtotalCents(item), 0n);
  const totalQuantity = state.items.reduce((sum, item) => sum + BigInt(item.quantity), 0n);
  $('cart-total').textContent = formatCents(totalCents);
  $('stat-products').textContent = state.items.length.toLocaleString('en-CA');
  $('stat-quantity').textContent = totalQuantity.toLocaleString('en-CA');
  $('stat-value').textContent = formatCents(totalCents);
}

// Draws the event table, newest first, green for ITEM_ADDED and red for ITEM_REMOVED
function renderEvents() {
  const body = $('events-body');
  body.replaceChildren();
  $('stat-events').textContent = state.events.length.toLocaleString('en-CA');

  if (state.events.length === 0) {
    body.append(placeholderRow(8, 'No events yet. Adding or removing a product will create one.'));
    return;
  }
  // Newest first for display; state.events stays in ascending ID order as returned by the API.
  for (const event of [...state.events].reverse()) {
    const added = event.eventType === 'ITEM_ADDED';
    const change = event.quantityChange;
    const occurred = new Date(event.occurredAt);

    body.append(el('tr', { className: added ? 'event-added' : 'event-removed' }, [
      el('td', { className: 'num', text: event.id }),
      el('td', {}, [el('span', { className: `badge ${added ? 'badge-added' : 'badge-removed'}`, text: event.eventType })]),
      el('td', { className: 'wrap', text: event.productId }),
      el('td', { className: `num ${change >= 0 ? 'positive' : 'negative'}`, text: (change > 0 ? '+' : '') + change }),
      el('td', { className: 'num', text: event.newQuantity }),
      el('td', { className: 'num', text: formatPrice(event.unitPrice) }),
      el('td', { text: occurred.toLocaleString('en-CA'), title: event.occurredAt }),
      el('td', { className: 'num', text: `v${event.schemaVersion}` }),
    ]));
  }
}

// Shows the success/error banner (optionally with a bullet list of field errors)
function showStatus(type, message, details = []) {
  const status = $('status');
  status.className = `status status-${type}`;
  status.replaceChildren(el('span', { text: message }));
  if (details.length > 0) {
    status.append(el('ul', {}, details.map((detail) => el('li', { text: detail }))));
  }
  status.hidden = false;
}

// Hides the banner
function clearStatus() {
  $('status').hidden = true;
}

// Puts backend validation messages under the matching form inputs
function showFieldErrors(fieldErrors) {
  document.querySelectorAll('[data-error-for]').forEach((node) => {
    const field = node.dataset.errorFor;
    const message = fieldErrors[field] || '';
    node.textContent = message;
    $(field).setAttribute('aria-invalid', message ? 'true' : 'false');
  });
}

// ---------- Loading data ----------

// GET /api/cart/items → replace state.items → render
async function loadCart() {
  try {
    state.items = await request(API.items);
    renderCart();
  } catch (error) {
    $('cart-body').replaceChildren(placeholderRow(6, `Could not load the cart: ${error.message}`, true));
    throw error;
  }
}

/**
 * Reads all events after the last one already seen, page by page, until a page comes back
 * shorter than the page size. This way events beyond the first 100 are never silently missed.
 */
async function loadNewEvents() {
  try {
    while (true) {
      const url = `${API.events}?afterId=${state.lastEventId}&limit=${EVENT_PAGE_SIZE}`;
      const page = await request(url);
      for (const event of page) {
        if (event.id > state.lastEventId) { // guards against overlapping refreshes
          state.events.push(event);
          state.lastEventId = event.id;
        }
      }
      if (page.length < EVENT_PAGE_SIZE) break;
    }
    renderEvents();
  } catch (error) {
    if (state.events.length === 0) {
      $('events-body').replaceChildren(placeholderRow(8, `Could not load events: ${error.message}`, true));
    }
    throw error;
  }
}

// Reloads cart and new events in parallel; returns false if either failed
async function refreshAll() {
  const results = await Promise.allSettled([loadCart(), loadNewEvents()]);
  const failed = results.find((result) => result.status === 'rejected');
  if (failed) {
    showStatus('error', `Could not refresh data: ${failed.reason.message}`);
    return false;
  }
  return true;
}

// ---------- Actions ----------

// Form submit → POST; button disabled while sending; reload from backend on success
async function addItem(event) {
  event.preventDefault();
  const form = event.currentTarget;
  const button = $('add-button');
  if (!form.reportValidity()) return;

  // Read inputs by ID: form.name would return the form's own name attribute, not the input.
  const body = {
    productId: $('productId').value,
    name: $('name').value,
    quantity: Number($('quantity').value),
    price: Number($('price').value),
  };

  button.disabled = true;
  button.textContent = 'Adding…';
  clearStatus();
  showFieldErrors({});

  try {
    const item = await request(API.items, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
      body: JSON.stringify(body),
    });
    form.reset();
    if (await refreshAll()) {
      showStatus('success', `Added ${body.quantity} × ${item.name}. Quantity in cart: ${item.quantity}.`);
    }
  } catch (error) {
    showFieldErrors(error.fieldErrors);
    const details = Object.entries(error.fieldErrors).map(([field, message]) => `${field}: ${message}`);
    showStatus('error', describeError(error), details);
  } finally {
    button.disabled = false;
    button.textContent = 'Add to Cart';
  }
}

// DELETE by item id; reload on success; on 404 reload too (item already gone)
async function removeItem(item, button) {
  button.disabled = true;
  clearStatus();
  try {
    await request(`${API.items}/${encodeURIComponent(item.id)}`, { method: 'DELETE' });
    if (await refreshAll()) {
      showStatus('success', `Removed ${item.name} from the cart.`);
    }
  } catch (error) {
    showStatus('error', describeError(error));
    if (error.status === 404) {
      await refreshAll(); // the item was already gone; show the current cart
    } else {
      button.disabled = false;
    }
  }
}

// Adds a short prefix explaining the status code to the backend message
function describeError(error) {
  switch (error.status) {
    case 400: return `Invalid request: ${error.message}`;
    case 404: return `Not found: ${error.message}`;
    case 409: return `Conflict: ${error.message}`;
    case 422: return `Cannot apply change: ${error.message}`;
    default: return error.message;
  }
}

// Refresh button handler
async function manualRefresh() {
  const button = $('refresh-button');
  button.disabled = true;
  clearStatus();
  try {
    if (await refreshAll()) showStatus('success', 'Cart and events refreshed.');
  } finally {
    button.disabled = false;
  }
}

// ---------- Startup ----------

document.addEventListener('DOMContentLoaded', () => {
  $('add-form').addEventListener('submit', addItem);
  $('refresh-button').addEventListener('click', manualRefresh);
  refreshAll();
});
