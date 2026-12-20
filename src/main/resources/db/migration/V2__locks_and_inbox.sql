create table customer_locks (
    customer_id varchar(64) primary key
);

create table processed_events (
    event_id     varchar(100) primary key,
    processed_at timestamp with time zone not null
);
