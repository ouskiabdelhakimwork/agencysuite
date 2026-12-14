import { AnalysisPoller, POLL_INTERVAL_MS, POLL_MAX_MS } from './analysis-poller';

/**
 * Horloge simulee : aucune attente reelle. Le « document » est un vrai Document jsdom dont on pilote
 * la visibilite.
 */
describe('AnalysisPoller', () => {
  let visibility: DocumentVisibilityState;
  let refresh: ReturnType<typeof vi.fn<() => Promise<void>>>;
  let poller: AnalysisPoller;

  /** Chaque lecture reussie rappelle sync() comme le fait l'ecran apres un chargement. */
  let pendingAfterRefresh: () => boolean;

  function setVisibility(state: DocumentVisibilityState): void {
    visibility = state;
    document.dispatchEvent(new Event('visibilitychange'));
  }

  beforeEach(() => {
    vi.useFakeTimers();
    visibility = 'visible';
    vi.spyOn(document, 'visibilityState', 'get').mockImplementation(() => visibility);
    pendingAfterRefresh = () => true;
    refresh = vi.fn<() => Promise<void>>().mockImplementation(() => {
      poller.sync(pendingAfterRefresh());
      return Promise.resolve();
    });
    poller = new AnalysisPoller({ refresh, document });
  });

  afterEach(() => {
    poller.destroy();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it('uses the intervals of the plan: 3 seconds, 2 minutes', () => {
    expect(POLL_INTERVAL_MS).toBe(3000);
    expect(POLL_MAX_MS).toBe(120_000);
  });

  it('makes no request, and sets no timer, when nothing is being analysed', async () => {
    poller.sync(false);
    await vi.advanceTimersByTimeAsync(60_000);

    expect(refresh).not.toHaveBeenCalled();
    expect(vi.getTimerCount()).toBe(0);
  });

  it('reads the state every 3 seconds while a file is being analysed', async () => {
    poller.sync(true);

    await vi.advanceTimersByTimeAsync(2999);
    expect(refresh).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1);
    expect(refresh).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(3000);
    expect(refresh).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(3000);
    expect(refresh).toHaveBeenCalledTimes(3);
  });

  it('stops by itself as soon as the last file leaves the analysis', async () => {
    poller.sync(true);
    await vi.advanceTimersByTimeAsync(3000);
    expect(refresh).toHaveBeenCalledTimes(1);

    pendingAfterRefresh = () => false;
    await vi.advanceTimersByTimeAsync(3000);
    expect(refresh).toHaveBeenCalledTimes(2);

    await vi.advanceTimersByTimeAsync(60_000);
    expect(refresh).toHaveBeenCalledTimes(2);
    expect(vi.getTimerCount()).toBe(0);
    expect(poller.timedOut()).toBe(false);
  });

  it('stops after 2 minutes and offers the manual refresh', async () => {
    poller.sync(true);

    await vi.advanceTimersByTimeAsync(POLL_MAX_MS);
    // Lectures a 3, 6, ... 117 s ; a 120 s on s'arrete au lieu de lire
    expect(refresh).toHaveBeenCalledTimes(39);
    expect(poller.timedOut()).toBe(true);

    await vi.advanceTimersByTimeAsync(60_000);
    expect(refresh).toHaveBeenCalledTimes(39);
    expect(vi.getTimerCount()).toBe(0);
  });

  it('does not restart by itself once timed out, even if the list is reloaded', async () => {
    poller.sync(true);
    await vi.advanceTimersByTimeAsync(POLL_MAX_MS);
    expect(poller.timedOut()).toBe(true);

    poller.sync(true);
    await vi.advanceTimersByTimeAsync(30_000);

    expect(refresh).toHaveBeenCalledTimes(39);
  });

  it('restarts a full 2-minute window after reset() (the user refreshed or uploaded)', async () => {
    poller.sync(true);
    await vi.advanceTimersByTimeAsync(POLL_MAX_MS);
    expect(poller.timedOut()).toBe(true);
    refresh.mockClear();

    poller.reset();
    expect(poller.timedOut()).toBe(false);
    poller.sync(true);
    await vi.advanceTimersByTimeAsync(POLL_MAX_MS);

    expect(refresh).toHaveBeenCalledTimes(39);
    expect(poller.timedOut()).toBe(true);
  });

  it('pauses while the browser tab is hidden and reads again on return', async () => {
    poller.sync(true);
    await vi.advanceTimersByTimeAsync(3000);
    expect(refresh).toHaveBeenCalledTimes(1);

    setVisibility('hidden');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(vi.getTimerCount()).toBe(0);

    setVisibility('visible');
    // Lecture immediate au retour, puis le minuteur repart
    expect(refresh).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(3000);
    expect(refresh).toHaveBeenCalledTimes(3);
  });

  it('does not count the hidden time in the 2 minutes', async () => {
    poller.sync(true);
    await vi.advanceTimersByTimeAsync(60_000);
    setVisibility('hidden');
    await vi.advanceTimersByTimeAsync(10 * 60_000);
    setVisibility('visible');
    expect(poller.timedOut()).toBe(false);

    // Il reste environ une minute d'affichage, pas zero
    await vi.advanceTimersByTimeAsync(30_000);
    expect(poller.timedOut()).toBe(false);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(poller.timedOut()).toBe(true);
  });

  it('makes no request on return to the tab when nothing is being analysed', async () => {
    poller.sync(false);
    setVisibility('hidden');
    setVisibility('visible');
    await vi.advanceTimersByTimeAsync(10_000);

    expect(refresh).not.toHaveBeenCalled();
  });

  it('does not start while the tab is hidden', async () => {
    visibility = 'hidden';
    poller.sync(true);
    await vi.advanceTimersByTimeAsync(30_000);

    expect(refresh).not.toHaveBeenCalled();
    expect(vi.getTimerCount()).toBe(0);
  });

  it('stops for good when the screen is left', async () => {
    poller.sync(true);
    await vi.advanceTimersByTimeAsync(3000);
    expect(refresh).toHaveBeenCalledTimes(1);

    poller.destroy();
    await vi.advanceTimersByTimeAsync(60_000);
    setVisibility('hidden');
    setVisibility('visible');

    expect(refresh).toHaveBeenCalledTimes(1);
    expect(vi.getTimerCount()).toBe(0);
  });

  it('ignores a late sync() after destroy()', async () => {
    poller.destroy();
    poller.sync(true);
    await vi.advanceTimersByTimeAsync(10_000);

    expect(refresh).not.toHaveBeenCalled();
  });
});
