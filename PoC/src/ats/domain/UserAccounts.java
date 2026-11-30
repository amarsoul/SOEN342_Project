package ats.domain;

import java.util.ArrayList;
import java.util.List;

// this is the registry of the user accounts (identity map, loaded from the database)
public class UserAccounts {

    private final List<UserAccount> accounts = new ArrayList<>();

    public void register(UserAccount u) {
        if (find(u.getUsername()) != null) {
            throw new DomainException("duplicate username " + u.getUsername());
        }
        accounts.add(u);
    }

    // the account with this username, or null
    public UserAccount find(String username) {
        for (UserAccount u : accounts) {
            if (u.getUsername().equalsIgnoreCase(username.trim())) {
                return u;
            }
        }
        return null;
    }

    public List<UserAccount> getAll() {
        return accounts;
    }
}
