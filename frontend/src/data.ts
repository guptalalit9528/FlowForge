import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useSession } from './session';

export function useData<T>(path: string, interval?: number) {
  const session = useSession();
  return useQuery({queryKey: [session.user?.id, path], queryFn: ({signal}) => session.request<T>(path, {signal}),
    enabled: Boolean(path && session.user), refetchInterval: interval});
}

export function useWrite<T, V>(operation: (variables: V) => Promise<T>, releasedPath?: string) {
  const cache = useQueryClient();
  return useMutation({mutationFn: operation, onSuccess: () => {
    // A completed assignment can revoke access before the task view refreshes.
    if (releasedPath) cache.removeQueries({predicate: q => q.queryKey[1] === releasedPath});
    void cache.invalidateQueries();
  }});
}
