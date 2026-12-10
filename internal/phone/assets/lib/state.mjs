// One read runs at a time. A notification during it asks for another read,
// since the server may have taken its snapshot before the new change.
export function stateReader(read, receive, failed) {
  let pending = null;
  let again = false;
  let epoch = 0;

  function refresh() {
    if (pending) {
      again = true;
      return pending;
    }
    const generation = epoch;
    const work = (async () => {
      do {
        again = false;
        try {
          const value = await read();
          if (generation !== epoch) return;
          receive(value);
        } catch (error) {
          if (generation !== epoch) return;
          failed(error);
        }
      } while (again && generation === epoch);
    })().finally(() => {
      if (pending === work) pending = null;
    });
    pending = work;
    return work;
  }

  return {
    refresh,
    invalidate() {
      epoch++;
      pending = null;
      again = false;
    }
  };
}
