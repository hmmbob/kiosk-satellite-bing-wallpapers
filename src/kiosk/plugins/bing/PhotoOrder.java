// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.bing;

import java.util.*;

/** Shared by both renderers on the state thread. History holds photo keys only. */
final class PhotoOrder {
    private static final int LIMIT=64;
    private final Deque<String> past=new ArrayDeque<>(), future=new ArrayDeque<>();
    private final List<Integer> bag=new ArrayList<>();
    private List<String> keys=Collections.emptyList();
    private boolean shuffle;
    private int position=-1;

    int position() { return position; }

    void update(List<String> photos,boolean random) {
        if(shuffle==random && keys.equals(photos)) return;
        String current=position<0?null:keys.get(position);
        keys=new ArrayList<>(photos);
        position=keys.isEmpty()?-1:Math.max(0,keys.indexOf(current));
        bag.clear();
        if(shuffle!=random) {
            past.clear();
            future.clear();
        } else {
            // A refresh can reorder or remove photos while the user is browsing.
            past.retainAll(keys);
            future.retainAll(keys);
        }
        shuffle=random;
    }

    boolean step(int direction) {
        int count=keys.size();
        if(count<2) return false;
        if(!shuffle) {
            position=(position+direction+count)%count;
            return true;
        }
        String current=keys.get(position);
        Deque<String> from=direction<0?past:future, to=direction<0?future:past;
        while(current.equals(from.peekLast())) from.removeLast();
        if(!from.isEmpty()) position=keys.indexOf(from.removeLast());
        else {
            if(direction<0) return false;
            if(bag.isEmpty()) {
                for(int i=0;i<count;i++) if(i!=position) bag.add(i);
                Collections.shuffle(bag);
            }
            position=bag.remove(bag.size()-1);
        }
        if(to.size()==LIMIT) to.removeFirst();
        to.addLast(current);
        return true;
    }
}
