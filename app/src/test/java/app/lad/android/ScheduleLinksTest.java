package app.lad.android;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScheduleLinksTest {
    @Test public void identitySurvivesRenameAndListReordering() throws Exception {
        var links = new ScheduleLinks();
        var task = new JSONObject().put("id","1").put("title","Помити третину посуду");
        String ref = links.add("home",task);
        var item = new JSONObject().put("ref",ref).put("title","Посуд").put("done",true);
        links.bind(new JSONArray().put(item));
        assertFalse(item.has("done"));
        var fresh = new ScheduleLinks();
        fresh.add("other",task);
        assertNull(fresh.resolve(item));
        fresh.add("home",task.put("title","Новий заголовок"));
        assertEquals("home",fresh.resolve(new JSONObject(item.toString())).list());
    }

    @Test public void habitAndGeneratedBreak() throws Exception {
        var links = new ScheduleLinks();
        var habit = new JSONObject().put("id","h").put("name","Пити 2.5 літри води щодня");
        String ref = links.add(null,habit);
        var water = new JSONObject().put("title","Пити воду (2,5 л)");
        assertTrue(links.resolve(water).habit());
        water.put("ref",ref).put("title","Склянка");
        var pause = new JSONObject().put("title","Перерва").put("ref","new");
        links.bind(new JSONArray().put(water).put(pause));
        assertSame(habit,links.resolve(water).data());
        links.add("newList",new JSONObject().put("id","x").put("title","Перерва"));
        assertNull(links.resolve(pause));
        assertEquals("new",pause.optString("origin"));
    }

    @Test public void ambiguousLegacyTitlesStayIndependent() throws Exception {
        var links = new ScheduleLinks();
        var task = new JSONObject().put("id","1").put("title","прибратися в кімнаті о 12 годині");
        var item = new JSONObject().put("title","Прибратися в кімнаті");
        links.add("home",task);
        assertSame(task,links.resolve(item).data());
        links.add("other",task);
        assertNull(links.resolve(item));
    }
}

